package com.bootfather.server;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * BootFather 服务端主启动入口。
 */
@SpringBootApplication(scanBasePackages = "com.bootfather")
public class BootFatherApplication {

    public static void main(String[] args) {
        SpringApplication.run(BootFatherApplication.class, args);
    }
}
