package com.blockandsole;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

@SpringBootApplication
@ConfigurationPropertiesScan
public class BlockAndSoleApplication {

    public static void main(String[] args) {
        SpringApplication.run(BlockAndSoleApplication.class, args);
    }
}
