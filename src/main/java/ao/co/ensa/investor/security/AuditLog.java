package ao.co.ensa.investor.security;

import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

/**
 * Access and activity log (contract: "logs de acesso e actividade").
 *
 * Each event is one line, written to the application log (logger "...AUDIT", visible with `docker logs ensa-api`)
 * and appended to a monthly file that survives container replacement:
 *   {app.upload.dir}/backups/audit/audit-YYYY-MM.log
 * That folder is never served: /uploads/backups is blocked by nginx and by SecurityConfig.
 *
 * Never logged: passwords, tokens, request bodies or query strings.
 * A failure to write the file never affects the request (the line is still in the application log).
 */
@Slf4j(topic = "ao.co.ensa.investor.AUDIT")   // under the app package: INFO is logged in every profile
@Component
public class AuditLog {

    private static final DateTimeFormatter TS = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final DateTimeFormatter MONTH = DateTimeFormatter.ofPattern("yyyy-MM");

    private final Path dir;
    private volatile boolean fileWarned = false;

    public AuditLog(@Value("${app.audit.dir:${app.upload.dir:./uploads}/backups/audit}") String dir) {
        this.dir = Paths.get(dir).toAbsolutePath().normalize();
    }

    /** event: short upper-case name (LOGIN_OK, LOGIN_FAILED, LOGIN_LOCKED, ACTIVITY, DENIED...). */
    public void event(String event, String user, String ip, String details) {
        String line = String.format("%s event=%s user=%s ip=%s %s",
            LocalDateTime.now().format(TS), event, clean(user), clean(ip), details == null ? "" : details).trim();
        log.info(line);
        writeFile(line);
    }

    /** Client address as seen by nginx (X-Real-IP is set by nginx and overwrites any client value). */
    public static String clientIp(HttpServletRequest request) {
        if (request == null) return "-";
        String real = request.getHeader("X-Real-IP");
        if (real != null && !real.isBlank()) return real.trim();
        return request.getRemoteAddr();
    }

    private synchronized void writeFile(String line) {
        try {
            Files.createDirectories(dir);
            Path file = dir.resolve("audit-" + LocalDateTime.now().format(MONTH) + ".log");
            Files.writeString(file, line + System.lineSeparator(), StandardCharsets.UTF_8,
                StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException | RuntimeException e) {
            if (!fileWarned) {
                fileWarned = true;
                log.warn("Audit file not writable in {} ({}); events stay in the application log only", dir, e.getMessage());
            }
        }
    }

    /** Keeps one event on one line and stops a value from faking extra fields. */
    private static String clean(String v) {
        if (v == null || v.isBlank()) return "-";
        String s = v.replaceAll("[\\s\\p{Cntrl}]+", "_");
        return s.length() > 120 ? s.substring(0, 120) : s;
    }
}
