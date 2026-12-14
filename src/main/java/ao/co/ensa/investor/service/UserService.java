package ao.co.ensa.investor.service;

import ao.co.ensa.investor.exception.BadRequestException;
import ao.co.ensa.investor.exception.ResourceNotFoundException;
import ao.co.ensa.investor.model.entity.Role;
import ao.co.ensa.investor.model.enums.RoleType;
import ao.co.ensa.investor.repository.RoleRepository;
import ao.co.ensa.investor.util.PasswordPolicy;
import org.springframework.security.crypto.password.PasswordEncoder;
import ao.co.ensa.investor.model.dto.UserDTO;
import ao.co.ensa.investor.model.entity.User;
import ao.co.ensa.investor.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class UserService {

    private final UserRepository userRepository;
    private final RoleRepository roleRepository;
    private final PasswordEncoder passwordEncoder;

    // ---- Administration (admin panel → /api/v1/admin/users, ADMIN only) ----

    @Transactional(readOnly = true)
    public List<UserDTO> listUsers() {
        return userRepository.findAll().stream().map(this::mapToDTO).collect(Collectors.toList());
    }

    /** Creates an active account (no activation e-mail). admin=true also grants the ADMIN role. */
    @Transactional
    public UserDTO createUser(String fullName, String username, String email, String password, boolean admin) {
        if (isBlank(fullName) || isBlank(username) || isBlank(email)) throw new BadRequestException("Nome, utilizador e e-mail são obrigatórios.");
        checkPassword(password);
        String u = username.trim(), e = email.trim().toLowerCase();
        if (userRepository.existsByUsername(u)) throw new BadRequestException("Já existe uma conta com este nome de utilizador.");
        if (userRepository.existsByEmail(e)) throw new BadRequestException("Já existe uma conta com este e-mail.");
        Set<Role> roles = new HashSet<>();
        roles.add(role(RoleType.INVESTOR));
        if (admin) roles.add(role(RoleType.ADMIN));
        User user = User.builder().fullName(fullName.trim()).username(u).email(e)
            .password(passwordEncoder.encode(password)).enabled(true).emailVerified(true).locked(false).roles(roles).build();
        return mapToDTO(userRepository.save(user));
    }

    @Transactional
    public void resetPassword(Long id, String password) {
        checkPassword(password);
        User user = userRepository.findById(id).orElseThrow(() -> new ResourceNotFoundException("User", "id", id));
        user.setPassword(passwordEncoder.encode(password));
        user.setUpdatedAt(LocalDateTime.now());
        userRepository.save(user);
    }

    @Transactional
    public UserDTO setAdmin(Long id, boolean admin) {
        User user = userRepository.findById(id).orElseThrow(() -> new ResourceNotFoundException("User", "id", id));
        Role adminRole = role(RoleType.ADMIN);
        boolean isAdmin = user.getRoles().stream().anyMatch(r -> r.getName() == RoleType.ADMIN);
        if (!admin && isAdmin && userRepository.findAll().stream()
                .filter(x -> x.getRoles().stream().anyMatch(r -> r.getName() == RoleType.ADMIN)).count() <= 1)
            throw new BadRequestException("Não é possível retirar o último administrador.");
        if (admin) user.getRoles().add(adminRole); else user.getRoles().removeIf(r -> r.getName() == RoleType.ADMIN);
        return mapToDTO(userRepository.save(user));
    }

    private Role role(RoleType t) {
        return roleRepository.findByName(t).orElseThrow(() -> new ResourceNotFoundException("Role", "name", t.name()));
    }
    private static boolean isBlank(String s) { return s == null || s.trim().isEmpty(); }
    private static void checkPassword(String p) {
        if (!PasswordPolicy.isValid(p)) throw new BadRequestException(PasswordPolicy.MESSAGE);
    }

    @Transactional(readOnly = true)
    public UserDTO getUserById(Long id) {
        User user = userRepository.findById(id)
            .orElseThrow(() -> new ResourceNotFoundException("User", "id", id));
        return mapToDTO(user);
    }

    @Transactional(readOnly = true)
    public UserDTO getUserByEmail(String email) {
        User user = userRepository.findByEmail(email)
            .orElseThrow(() -> new ResourceNotFoundException("User", "email", email));
        return mapToDTO(user);
    }

    private UserDTO mapToDTO(User user) {
        return UserDTO.builder()
            .id(user.getId())
            .username(user.getUsername())
            .email(user.getEmail())
            .fullName(user.getFullName())
            .phoneNumber(user.getPhoneNumber())
            .gender(user.getGender())
            .roles(user.getRoles().stream()
                .map(role -> role.getName().name())
                .collect(Collectors.toSet()))
            .emailVerified(user.isEmailVerified())
            .lastLoginAt(user.getLastLoginAt())
            .build();
    }
}
