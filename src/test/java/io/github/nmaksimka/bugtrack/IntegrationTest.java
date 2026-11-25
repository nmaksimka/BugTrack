package io.github.nmaksimka.bugtrack;

import io.github.nmaksimka.bugtrack.security.CurrentUser;
import io.github.nmaksimka.bugtrack.user.UserRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.transaction.annotation.Transactional;
import org.testcontainers.containers.PostgreSQLContainer;

@SpringBootTest(properties = "bugtrack.storage-dir=target/test-storage")
@Transactional
public abstract class IntegrationTest {

    @ServiceConnection
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17.6");

    static {
        POSTGRES.start();
    }

    @Autowired
    protected UserRepository users;

    protected CurrentUser demoUser(String name) {
        return CurrentUser.from(users.findByEmail(name + "@bugtrack.local").orElseThrow());
    }
}
