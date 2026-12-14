package ao.co.ensa.investor.exception;

/** Login refused because the account or the address is temporarily locked (HTTP 429). */
public class TooManyLoginAttemptsException extends RuntimeException {

    private final long retryAfterSeconds;

    public TooManyLoginAttemptsException(long retryAfterSeconds) {
        super("Demasiadas tentativas falhadas. O acesso foi bloqueado temporariamente; tente novamente dentro de "
            + Math.max(1, (retryAfterSeconds + 59) / 60) + " minuto(s).");
        this.retryAfterSeconds = retryAfterSeconds;
    }

    public long getRetryAfterSeconds() {
        return retryAfterSeconds;
    }
}
