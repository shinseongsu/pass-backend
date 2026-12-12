package com.pass.auth.infrastructure.mail

import com.pass.auth.application.AuthSettings
import com.pass.auth.application.port.Mailer
import com.pass.auth.application.port.OutgoingMail
import com.pass.auth.domain.EmailAddress
import com.pass.support.logging.field
import jakarta.annotation.PreDestroy
import java.util.concurrent.Executors
import org.slf4j.LoggerFactory
import org.slf4j.MDC
import org.springframework.mail.SimpleMailMessage
import org.springframework.mail.javamail.JavaMailSender
import org.springframework.stereotype.Component
import org.springframework.transaction.support.TransactionSynchronization
import org.springframework.transaction.support.TransactionSynchronizationManager

/**
 * SMTP (Mailpit locally, 09 14장). Sends in the background after the transaction commits, three tries with
 * back-off (09 10장). A failure is logged; the user can ask for the mail again. Addresses are logged masked.
 */
@Component
class SmtpMailer(
    private val sender: JavaMailSender,
    private val settings: AuthSettings,
    private val sleep: (Long) -> Unit = Thread::sleep,
) : Mailer {
    private val log = LoggerFactory.getLogger("auth.mail")
    private val executor = Executors.newVirtualThreadPerTaskExecutor()

    override fun send(mail: OutgoingMail) {
        val context = MDC.getCopyOfContextMap().orEmpty()
        val task = Runnable { MDC.setContextMap(context); try { deliver(mail) } finally { MDC.clear() } }
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(object : TransactionSynchronization {
                override fun afterCommit() { executor.execute(task) }
            })
        } else {
            executor.execute(task)
        }
    }

    internal fun deliver(mail: OutgoingMail) {
        val message = SimpleMailMessage().apply { from = settings.mail.from; setTo(mail.to); subject = mail.subject; text = mail.body }
        for (attempt in 1..ATTEMPTS) {
            try {
                sender.send(message)
                log.atInfo().field("event", "auth.mail.sent").field("result", "ok").field("to", EmailAddress.masked(mail.to)).log("auth.mail.sent")
                return
            } catch (failure: RuntimeException) {
                if (attempt == ATTEMPTS) {
                    log.atWarn().field("event", "auth.mail.failed").field("result", "failed").field("to", EmailAddress.masked(mail.to))
                        .field("errorClass", failure.javaClass.simpleName).log("auth.mail.failed")
                    return
                }
                sleep(BACKOFF_MILLIS * attempt)
            }
        }
    }

    @PreDestroy
    fun close() = executor.close()

    private companion object {
        const val ATTEMPTS = 3
        const val BACKOFF_MILLIS = 1_000L
    }
}
