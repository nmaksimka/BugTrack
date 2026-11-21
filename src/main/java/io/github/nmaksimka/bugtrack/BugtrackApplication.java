package io.github.nmaksimka.bugtrack;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableAsync;

@EnableAsync
@SpringBootApplication
public class BugtrackApplication {

	public static void main(String[] args) {
		SpringApplication.run(BugtrackApplication.class, args);
	}

}
