package io.github.nmaksimka.bugtrack.user;

import io.github.nmaksimka.bugtrack.common.DomainException;
import io.github.nmaksimka.bugtrack.common.LocalTimes;
import io.github.nmaksimka.bugtrack.common.NotFoundException;
import org.springframework.data.domain.Sort;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

@Service
public class AdminService {
    private static final String ALPHABET = "abcdefghjkmnpqrstuvwxyzABCDEFGHJKLMNPQRSTUVWXYZ23456789";
    private static final int PASSWORD_LENGTH = 10;

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final SecureRandom secureRandom = new SecureRandom();

    public AdminService(UserRepository userRepository, PasswordEncoder passwordEncoder) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
    }

    @Transactional(readOnly = true)
    public List<UserView> users() {
        return userRepository.findAll(Sort.by("name")).stream()
                .map(user -> new UserView(user.getId(), user.getName(), user.getEmail(), user.isAdmin(), user.isActive(),
                        LocalTimes.of(user.getCreatedAt())))
                .toList();
    }

    @Transactional
    public void block(UUID adminId, UUID userId) {
        if(adminId.equals(userId)){
            throw new DomainException("Нельзя заблокировать самого себя");
        }
        find(userId).block();
    }

    @Transactional
    public void unblock(UUID userId) {
        find(userId).unblock();
    }

    @Transactional
    public String resetPassword(UUID userId) {
        StringBuilder password = new StringBuilder(PASSWORD_LENGTH);
        for (int i = 0; i < PASSWORD_LENGTH; i++) {
            password.append(ALPHABET.charAt(secureRandom.nextInt(ALPHABET.length())));
        }
        find(userId).changePassword(passwordEncoder.encode(password));
        return password.toString();
    }

    private User find(UUID userId) {
        return userRepository.findById(userId).orElseThrow(() -> new NotFoundException("Пользователь не найден"));
    }

    public record UserView(UUID id, String name, String email, boolean admin, boolean active, LocalDateTime createdAt) {
    }
}
