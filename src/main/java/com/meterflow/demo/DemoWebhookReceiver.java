package com.meterflow.demo;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/** A local webhook receiver for demos: POST /demo/webhooks records what arrives. */
@RestController
@Profile("demo")
class DemoWebhookReceiver {

    private static final Logger log = LoggerFactory.getLogger(DemoWebhookReceiver.class);
    private final List<Map<String, Object>> received = Collections.synchronizedList(new ArrayList<>());

    @PostMapping("/demo/webhooks")
    ResponseEntity<Void> receive(@RequestHeader("MeterFlow-Event") String event,
                                 @RequestHeader("MeterFlow-Signature") String signature, @RequestBody String body) {
        log.info("[demo receiver] {} signature={} body={}", event, signature, body);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("event", event);
        m.put("signature", signature);
        m.put("body", body);
        received.add(m);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/demo/webhooks")
    List<Map<String, Object>> list() {
        return received;
    }
}
