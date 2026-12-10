package com.meterflow.invoicing.internal;

import com.meterflow.invoicing.InvoiceStatus;
import com.meterflow.subscriptions.SubscriptionService;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.springframework.batch.core.Job;
import org.springframework.batch.core.Step;
import org.springframework.batch.core.configuration.annotation.StepScope;
import org.springframework.batch.core.job.builder.JobBuilder;
import org.springframework.batch.core.partition.support.Partitioner;
import org.springframework.batch.core.repository.JobRepository;
import org.springframework.batch.core.step.builder.StepBuilder;
import org.springframework.batch.item.ExecutionContext;
import org.springframework.batch.item.ItemWriter;
import org.springframework.batch.repeat.RepeatStatus;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.task.TaskExecutor;
import org.springframework.data.domain.Limit;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.transaction.PlatformTransactionManager;

/**
 * The billing run as a Spring Batch job:
 * <ol>
 *   <li>convertTrials - convert or expire ended trials so they are billed correctly</li>
 *   <li>billCustomers - partitioned by hash(customer id); each partition reads due subscriptions in
 *       chunks and creates draft invoices (restartable, keyset reader state saved per chunk)</li>
 *   <li>finaliseDrafts - finalises the drafts (numbers, credits, InvoiceFinalised event)</li>
 * </ol>
 */
@Configuration
class BillingJobConfig {

    static final String JOB_NAME = "billingRun";

    @Bean
    Job billingRunJob(JobRepository repo, Step convertTrials, Step billCustomers, Step finaliseDrafts) {
        return new JobBuilder(JOB_NAME, repo).start(convertTrials).next(billCustomers).next(finaliseDrafts).build();
    }

    @Bean
    Step convertTrials(JobRepository repo, PlatformTransactionManager tm, SubscriptionService subscriptions) {
        return new StepBuilder("convertTrials", repo).tasklet((contribution, ctx) -> {
            contribution.incrementWriteCount(subscriptions.processTrials());
            return RepeatStatus.FINISHED;
        }, tm).build();
    }

    @Bean
    TaskExecutor billingPartitionExecutor(@Value("${meterflow.billing.partitions:4}") int partitions) {
        var ex = new ThreadPoolTaskExecutor();
        ex.setCorePoolSize(partitions);
        ex.setMaxPoolSize(partitions);
        ex.setThreadNamePrefix("billing-");
        ex.initialize();
        return ex;
    }

    @Bean
    Partitioner customerHashPartitioner() {
        return gridSize -> {
            Map<String, ExecutionContext> map = new HashMap<>();
            for (int i = 0; i < gridSize; i++) {
                var ctx = new ExecutionContext();
                ctx.putInt("partition", i);
                ctx.putInt("grid", gridSize);
                map.put("partition" + i, ctx);
            }
            return map;
        };
    }

    @Bean
    Step billCustomers(JobRepository repo, Step billCustomersWorker, Partitioner customerHashPartitioner,
                       TaskExecutor billingPartitionExecutor, @Value("${meterflow.billing.partitions:4}") int partitions) {
        return new StepBuilder("billCustomers", repo)
                .partitioner("billCustomersWorker", customerHashPartitioner)
                .step(billCustomersWorker)
                .gridSize(partitions)
                .taskExecutor(billingPartitionExecutor)
                .build();
    }

    @Bean
    Step billCustomersWorker(JobRepository repo, PlatformTransactionManager tm, KeysetIdReader dueSubscriptionReader,
                             ItemWriter<UUID> billingWriter, @Value("${meterflow.billing.chunk-size:50}") int chunk) {
        return new StepBuilder("billCustomersWorker", repo).<UUID, UUID>chunk(chunk, tm)
                .reader(dueSubscriptionReader).writer(billingWriter).build();
    }

    @Bean
    @StepScope
    KeysetIdReader dueSubscriptionReader(SubscriptionService subscriptions,
                                         @Value("#{stepExecutionContext['partition']}") Integer partition,
                                         @Value("#{stepExecutionContext['grid']}") Integer grid,
                                         @Value("#{jobParameters['runAt']}") String runAt) {
        Instant at = Instant.parse(runAt);
        return new KeysetIdReader("lastSubscriptionId", 200,
                (after, limit) -> subscriptions.dueForBilling(at, partition, grid, after, limit));
    }

    @Bean
    @StepScope
    ItemWriter<UUID> billingWriter(BillingService billing, BillingFaultInjector faults,
                                   @Value("#{jobParameters['runAt']}") String runAt) {
        Instant at = Instant.parse(runAt);
        return chunk -> {
            for (UUID subscriptionId : chunk) {
                billing.billDue(subscriptionId, at);
                faults.tick();
            }
        };
    }

    @Bean
    Step finaliseDrafts(JobRepository repo, PlatformTransactionManager tm, KeysetIdReader draftInvoiceReader,
                        ItemWriter<UUID> finaliseWriter) {
        return new StepBuilder("finaliseDrafts", repo).<UUID, UUID>chunk(100, tm)
                .reader(draftInvoiceReader).writer(finaliseWriter).build();
    }

    @Bean
    @StepScope
    KeysetIdReader draftInvoiceReader(InvoiceRepository invoices,
                                      @Value("${meterflow.billing.auto-finalise:true}") boolean autoFinalise,
                                      @Value("#{jobParameters['runAt']}") String runAt) {
        Instant at = Instant.parse(runAt);
        return new KeysetIdReader("lastInvoiceId", 500, (after, limit) -> !autoFinalise ? java.util.List.of()
                : invoices.findIdsByStatusAfter(InvoiceStatus.DRAFT, at, after == null ? new UUID(0, 0) : after,
                Limit.of(limit)));
    }

    @Bean
    @StepScope
    ItemWriter<UUID> finaliseWriter(BillingService billing, BillingFaultInjector faults) {
        return chunk -> {
            for (UUID id : chunk) {
                billing.finalise(id);
            }
        };
    }
}
