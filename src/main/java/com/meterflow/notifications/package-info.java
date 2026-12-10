/**
 * Notifications: customer notifications (mock e-mail, stored and logged) and outgoing webhooks
 * (HMAC-signed, retried with exponential backoff, every attempt logged, replayable). Observer
 * pattern: this module only listens to events published by other modules.
 */
@org.springframework.modulith.ApplicationModule(displayName = "Notifications")
package com.meterflow.notifications;
