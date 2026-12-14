package ao.co.ensa.investor.util;

import java.util.regex.Pattern;

/**
 * Password policy for NEW passwords (registration, password reset, accounts created or reset in the admin panel).
 * Existing passwords keep working: the policy is never applied at login.
 */
public final class PasswordPolicy {

    /** At least 10 characters, with an upper-case letter, a lower-case letter, a digit and a symbol. Max 100. */
    public static final String REGEX = "^(?=.*[a-z])(?=.*[A-Z])(?=.*\\d)(?=.*[^A-Za-z0-9]).{10,100}$";

    public static final String MESSAGE =
        "A palavra-passe deve ter pelo menos 10 caracteres, com maiúscula, minúscula, número e símbolo.";

    private static final Pattern PATTERN = Pattern.compile(REGEX);

    private PasswordPolicy() { }

    public static boolean isValid(String password) {
        return password != null && PATTERN.matcher(password).matches();
    }
}
