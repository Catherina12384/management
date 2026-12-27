package com.phoenix.management;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest(properties = "APP_PASSWORD=test-only-password")
class ManagementApplicationTests {

	@Test
	void contextLoads() {
	}

}