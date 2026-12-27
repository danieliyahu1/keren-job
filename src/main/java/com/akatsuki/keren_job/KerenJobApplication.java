package com.akatsuki.keren_job;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
public class KerenJobApplication {

	public static void main(String[] args) {
		SpringApplication.run(KerenJobApplication.class, args);
	}

}
