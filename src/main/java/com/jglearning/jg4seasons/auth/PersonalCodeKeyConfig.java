package com.jglearning.jg4seasons.auth;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/** 개인 코드 암호화 키 설정(ADR 0054). AuthConfig와 나눠 두어 키 검사 테스트가 pepper·JWT 설정 없이 돈다 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(PersonalCodeKeyProperties.class)
public class PersonalCodeKeyConfig {}
