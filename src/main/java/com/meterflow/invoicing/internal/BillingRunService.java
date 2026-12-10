package com.meterflow.invoicing.internal;

import com.meterflow.invoicing.BillingRunResult;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Date;
import java.util.concurrent.locks.ReentrantLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.batch.core.BatchStatus;
import org.springframework.batch.core.ExitStatus;
import org.springframework.batch.core.Job;
import org.springframework.batch.core.JobExecution;
import org.springframework.batch.core.JobParameters;
import org.springframework.batch.core.JobParametersBuilder;
import org.springframework.batch.core.StepExecution;
import org.springframework.batch.core.explore.JobExplorer;
import org.springframework.batch.core.launch.JobLauncher;
import org.springframework.batch.core.repository.JobRepository;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

/**
 * Launches (or restarts) billing runs. A run is identified by its {@code runAt} instant: launching
 * the same runAt again after a failure restarts the failed execution where it stopped. After a hard
 * kill the execution is left STARTED; it is marked FAILED on the next start-up so it can restart.
 */
@Service
public class BillingRunService {

    private static final Logger log = LoggerFactory.getLogger(BillingRunService.class);

    private final JobLauncher launcher;
    private final Job job;
    private final JobRepository repository;
    private final JobExplorer explorer;
    private final Clock clock;
    private final ReentrantLock lock = new ReentrantLock();

    BillingRunService(JobLauncher launcher, Job billingRunJob, JobRepository repository, JobExplorer explorer, Clock clock) {
        this.launcher = launcher;
        this.job = billingRunJob;
        this.repository = repository;
        this.explorer = explorer;
        this.clock = clock;
    }

    public BillingRunResult run(Instant runAt) {
        if (!lock.tryLock()) throw new IllegalStateException("a billing run is already in progress");
        try {
            JobParameters params = new JobParametersBuilder().addString("runAt", runAt.toString()).toJobParameters();
            JobExecution last = repository.getLastJobExecution(BillingJobConfig.JOB_NAME, params);
            if (last != null && last.getStatus() == BatchStatus.COMPLETED) return result(last, false);
            if (last != null && last.getStatus().isRunning()) markAbandoned(last);
            boolean restart = last != null;
            JobExecution exec = launcher.run(job, params);
            log.info("Billing run {} for {} finished: {}", exec.getId(), runAt, exec.getStatus());
            return result(exec, restart);
        } catch (Exception e) {
            throw new IllegalStateException("billing run failed to launch: " + e.getMessage(), e);
        } finally {
            lock.unlock();
        }
    }

    /** Most recent billing run executions (all attempts, including failed ones that were restarted). */
    public java.util.List<BillingRunResult> history() {
        var out = new java.util.ArrayList<BillingRunResult>();
        for (var instance : explorer.getJobInstances(BillingJobConfig.JOB_NAME, 0, 50)) {
            for (var e : explorer.getJobExecutions(instance)) out.add(result(e, false));
        }
        out.sort(java.util.Comparator.comparingLong(BillingRunResult::jobExecutionId).reversed());
        return out;
    }

    public BillingRunResult runNow() {
        return run(clock.instant().truncatedTo(ChronoUnit.SECONDS));
    }

    @Scheduled(cron = "${meterflow.billing.cron:0 5 * * * *}")
    void scheduled() {
        run(clock.instant().truncatedTo(ChronoUnit.HOURS));
    }

    /** Executions left STARTED by a killed process cannot be running after a restart: mark them FAILED. */
    @EventListener(ApplicationReadyEvent.class)
    void recoverAbandoned() {
        for (JobExecution e : explorer.findRunningJobExecutions(BillingJobConfig.JOB_NAME)) {
            markAbandoned(e);
        }
    }

    private void markAbandoned(JobExecution e) {
        log.warn("Marking abandoned billing execution {} as FAILED so it can be restarted", e.getId());
        Date now = new Date();
        for (StepExecution s : e.getStepExecutions()) {
            if (s.getStatus().isRunning()) {
                s.setStatus(BatchStatus.FAILED);
                s.setExitStatus(ExitStatus.FAILED.addExitDescription("abandoned after crash"));
                s.setEndTime(now.toInstant().atZone(java.time.ZoneOffset.UTC).toLocalDateTime());
                repository.update(s);
            }
        }
        e.setStatus(BatchStatus.FAILED);
        e.setExitStatus(ExitStatus.FAILED.addExitDescription("abandoned after crash"));
        e.setEndTime(now.toInstant().atZone(java.time.ZoneOffset.UTC).toLocalDateTime());
        repository.update(e);
    }

    private static BillingRunResult result(JobExecution e, boolean restarted) {
        long created = 0, finalised = 0;
        for (StepExecution s : e.getStepExecutions()) {
            if (s.getStepName().startsWith("billCustomersWorker")) created += s.getWriteCount();
            if (s.getStepName().equals("finaliseDrafts")) finalised += s.getWriteCount();
        }
        String runAt = e.getJobParameters().getString("runAt");
        return new BillingRunResult(e.getId(), e.getStatus().name(), runAt == null ? null : Instant.parse(runAt),
                e.getStartTime() == null ? null : e.getStartTime().toInstant(java.time.ZoneOffset.UTC),
                e.getEndTime() == null ? null : e.getEndTime().toInstant(java.time.ZoneOffset.UTC),
                created, finalised, restarted, e.getExitStatus().getExitDescription());
    }
}
