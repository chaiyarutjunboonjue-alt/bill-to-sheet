package com.billtosheet;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

@SpringBootApplication
@ConfigurationPropertiesScan
public class BillToSheetApplication {
    public static void main(String[] args) {
        SpringApplication.run(BillToSheetApplication.class, args);
    }
}
