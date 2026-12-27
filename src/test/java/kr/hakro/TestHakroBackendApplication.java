package kr.hakro;

import org.springframework.boot.SpringApplication;

public class TestHakroBackendApplication {

    public static void main(String[] args) {
        SpringApplication.from(HakroBackendApplication::main).with(TestcontainersConfiguration.class).run(args);
    }

}
