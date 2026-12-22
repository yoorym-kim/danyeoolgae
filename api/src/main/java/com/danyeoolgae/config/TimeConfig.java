package com.danyeoolgae.config;

import java.time.Clock;
import java.time.ZoneId;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class TimeConfig {
    /** 세션 시작 시각처럼 사용자에게 보이는 시각의 기준. 서버 기본 시간대에 기대지 않는다. */
    public static final ZoneId KOREA = ZoneId.of("Asia/Seoul");

    @Bean
    public Clock clock() { return Clock.system(KOREA); }
}
