package dev.dimlu.core;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;

import org.mybatis.spring.annotation.MapperScan;

/** 入口只装配：不写业务逻辑。 */
@SpringBootApplication
@MapperScan(basePackages = "dev.dimlu.core", markerInterface = BaseMapper.class)
@ConfigurationPropertiesScan(basePackages = "dev.dimlu.core.common.config")
public class DimluApplication {

    public static void main(String[] args) {
        SpringApplication.run(DimluApplication.class, args);
    }
}
