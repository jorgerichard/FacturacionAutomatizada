package com.businessflow.auth.config;

import com.businessflow.auth.entity.UserEntity;
import com.businessflow.auth.repository.UserRepository;
import org.springframework.beans.factory.annotation.Value;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.CommandLineRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.crypto.password.PasswordEncoder;

@Configuration
public class DataSeeder {

    private static final Logger logger = LoggerFactory.getLogger(DataSeeder.class);

    @Bean
    CommandLineRunner seedData(UserRepository userRepository,
                               PasswordEncoder passwordEncoder,
                               @Value("${businessflow.seed.admin.username:}") String adminUsername,
                               @Value("${businessflow.seed.admin.password:}") String adminPassword,
                               @Value("${businessflow.seed.user.username:}") String userUsername,
                               @Value("${businessflow.seed.user.password:}") String userPassword) {
        return args -> {
            long count = userRepository.count();
            if (count > 0) {
                logger.info("Authentication database already has users. Skipping development-user seeding.");
                return;
            }

            if (adminUsername.isBlank() || adminPassword.isBlank()
                    || userUsername.isBlank() || userPassword.isBlank()) {
                logger.warn("No development users were created; configure both user credentials locally to enable login.");
                return;
            }

            userRepository.save(new UserEntity(adminUsername, passwordEncoder.encode(adminPassword), "ADMIN"));
            userRepository.save(new UserEntity(userUsername, passwordEncoder.encode(userPassword), "USER"));
            logger.info("Development users were created from local configuration.");
        };
    }
}
