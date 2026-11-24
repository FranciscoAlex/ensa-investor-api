package ao.co.ensa.investor.controller;

import ao.co.ensa.investor.model.dto.UserDTO;
import ao.co.ensa.investor.service.UserService;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/** Account management for the admin panel. Protected by SecurityConfig: /api/v1/admin/** requires ROLE_ADMIN. */
@RestController
@RequestMapping("/api/v1/admin/users")
@RequiredArgsConstructor
@Tag(name = "Admin - Users", description = "Account management (ADMIN only)")
@SecurityRequirement(name = "Bearer Authentication")
public class AdminUserController {

    private final UserService userService;

    @GetMapping
    public List<UserDTO> list() { return userService.listUsers(); }

    @PostMapping
    public ResponseEntity<UserDTO> create(@RequestBody Map<String, Object> b) {
        UserDTO u = userService.createUser(str(b, "fullName"), str(b, "username"), str(b, "email"), str(b, "password"),
                Boolean.TRUE.equals(b.get("admin")));
        return ResponseEntity.status(HttpStatus.CREATED).body(u);
    }

    @PutMapping("/{id}/password")
    public ResponseEntity<Void> resetPassword(@PathVariable Long id, @RequestBody Map<String, Object> b) {
        userService.resetPassword(id, str(b, "password"));
        return ResponseEntity.noContent().build();
    }

    @PutMapping("/{id}/admin")
    public UserDTO setAdmin(@PathVariable Long id, @RequestBody Map<String, Object> b) {
        return userService.setAdmin(id, Boolean.TRUE.equals(b.get("admin")));
    }

    private static String str(Map<String, Object> b, String k) { Object v = b.get(k); return v == null ? null : v.toString(); }
}
