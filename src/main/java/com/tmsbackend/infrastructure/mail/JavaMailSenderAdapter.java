package com.tmsbackend.infrastructure.mail;

import com.tmsbackend.domain.model.MailAttachment;
import com.tmsbackend.domain.model.MailSenderSettings;
import com.tmsbackend.domain.port.MailSenderPort;
import jakarta.mail.internet.MimeMessage;
import java.util.List;
import java.util.Properties;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Component;

// SMTP host/port/credentials come from the database (mail_sender_settings,
// editable via Mail Configuration), not static application.yaml config -
// a JavaMailSenderImpl is built fresh per send so editing settings takes
// effect on the next scheduled tick without an app restart.
@Component
public class JavaMailSenderAdapter implements MailSenderPort {
    @Override
    public void send(MailSenderSettings senderSettings, List<String> toAddresses, String subject, String htmlBody) {
        send(senderSettings, toAddresses, subject, htmlBody, List.of());
    }

    @Override
    public void send(
            MailSenderSettings senderSettings,
            List<String> toAddresses,
            String subject,
            String htmlBody,
            List<MailAttachment> attachments) {
        JavaMailSenderImpl mailSender = new JavaMailSenderImpl();
        mailSender.setHost(senderSettings.smtpHost());
        mailSender.setPort(senderSettings.smtpPort());
        // Password is optional: an SMTP relay that accepts mail without a
        // login (common on plant/intranet networks) gets no AUTH attempt -
        // forcing mail.smtp.auth=true with a blank password fails the send.
        boolean authenticate = senderSettings.password() != null && !senderSettings.password().isBlank();
        if (authenticate) {
            mailSender.setUsername(senderSettings.senderEmail());
            mailSender.setPassword(senderSettings.password());
        }

        Properties props = mailSender.getJavaMailProperties();
        props.put("mail.transport.protocol", "smtp");
        props.put("mail.smtp.auth", String.valueOf(authenticate));
        props.put("mail.smtp.starttls.enable", String.valueOf(senderSettings.enableSsl()));
        props.put("mail.smtp.timeout", "10000");
        props.put("mail.smtp.connectiontimeout", "10000");

        try {
            MimeMessage message = mailSender.createMimeMessage();
            MimeMessageHelper helper = new MimeMessageHelper(message, !attachments.isEmpty(), "UTF-8");
            helper.setFrom(senderSettings.senderEmail(), senderSettings.senderName());
            helper.setTo(toAddresses.toArray(new String[0]));
            helper.setSubject(subject);
            helper.setText(htmlBody, true);
            for (MailAttachment attachment : attachments) {
                helper.addAttachment(attachment.fileName(), new ByteArrayResource(attachment.data()), attachment.contentType());
            }
            mailSender.send(message);
        } catch (Exception e) {
            throw new IllegalStateException("Failed to send mail: " + e.getMessage(), e);
        }
    }
}
