package dev.booking.sports.notification.email;

public record EmailMessage(String to, String toName, String subject, String htmlBody,
        BookingReminderReference reminder) {
    public EmailMessage(String to, String toName, String subject, String htmlBody) {
        this(to, toName, subject, htmlBody, null);
    }
}
