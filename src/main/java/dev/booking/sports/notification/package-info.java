/**
 * Outbound notifications.
 */
@org.springframework.modulith.ApplicationModule(
		displayName = "Notification",
		allowedDependencies = { "identity :: events", "identity :: api", "booking :: events", "booking :: api", "court :: api", "shared" })
package dev.booking.sports.notification;
