package ao.co.ensa.investor.model.dto;

import ao.co.ensa.investor.util.PasswordPolicy;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class RegisterRequest {

    @NotBlank(message = "Full name is required")
    @Size(min = 3, max = 150, message = "Full name must be between 3 and 150 characters")
    private String fullName;

    @NotBlank(message = "Username is required")
    @Size(min = 3, max = 50, message = "Username must be between 3 and 50 characters")
    private String username;

    @NotBlank(message = "Email is required")
    @Email(message = "Invalid email format")
    private String email;

    @NotBlank(message = "Password is required")
    @Pattern(regexp = PasswordPolicy.REGEX, message = PasswordPolicy.MESSAGE)   // new passwords only; login is not affected
    private String password;

    @Size(max = 20, message = "Phone number max 20 characters")
    private String phoneNumber;

    @Size(max = 20, message = "NIF max 20 characters")
    private String nif;  // Angola Tax ID

    @Size(max = 20, message = "Gender max 20 characters (e.g. M, F, OTHER)")
    private String gender;
}
