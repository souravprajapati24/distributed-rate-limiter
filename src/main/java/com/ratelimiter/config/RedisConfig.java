package com.ratelimiter.config;

import io.lettuce.core.ClientOptions;
import io.lettuce.core.TimeoutOptions;
import io.lettuce.core.api.StatefulConnection;
import org.apache.commons.pool2.impl.GenericObjectPoolConfig;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.connection.lettuce.LettucePoolingClientConfiguration;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.serializer.StringRedisSerializer;

import java.time.Duration;

@Configuration
public class RedisConfig {

    @Value("${spring.data.redis.host}")
    private String redisHost;

    @Value("${spring.data.redis.port}")
    private int redisPort;

    @Value("${rate-limiter.redis.pool.max-total:50}")
    private int maxTotal;

    @Value("${rate-limiter.redis.pool.max-idle:20}")
    private int maxIdle;

    @Value("${rate-limiter.redis.pool.min-idle:5}")
    private int minIdle;

    @Bean
    public LettuceConnectionFactory redisConnectionFactory() {
        RedisStandaloneConfiguration serverConfig =
                new RedisStandaloneConfiguration(redisHost, redisPort);

        LettucePoolingClientConfiguration poolClientConfig =
                LettucePoolingClientConfiguration.builder()
                        .poolConfig(buildPoolConfig())
                        .commandTimeout(Duration.ofMillis(2000))
                        .clientOptions(ClientOptions.builder()
                                .timeoutOptions(TimeoutOptions.enabled(Duration.ofMillis(2000)))
                                .build())
                        .build();

        return new LettuceConnectionFactory(serverConfig, poolClientConfig);
    }

    private GenericObjectPoolConfig<StatefulConnection<?,?>> buildPoolConfig() {
        GenericObjectPoolConfig<StatefulConnection<?,?>> poolConfig = new GenericObjectPoolConfig<>();

        poolConfig.setMaxTotal(maxTotal);
        poolConfig.setMaxIdle(maxIdle);
        poolConfig.setMinIdle(minIdle);
        poolConfig.setMaxWait(Duration.ofMillis(2000));

        poolConfig.setTestOnBorrow(true);
        poolConfig.setTestWhileIdle(true);
        poolConfig.setTimeBetweenEvictionRuns(Duration.ofMinutes(1));

        return poolConfig;
    }


    @Bean
    public RedisTemplate<String, Object> redisTemplate(LettuceConnectionFactory connectionFactory) {
        RedisTemplate<String, Object> template = new RedisTemplate<>();
        template.setConnectionFactory(connectionFactory);


        StringRedisSerializer stringSerializer = new StringRedisSerializer();
        template.setKeySerializer(stringSerializer);
        template.setValueSerializer(stringSerializer);
        template.setHashKeySerializer(stringSerializer);
        template.setHashValueSerializer(stringSerializer);
        template.setDefaultSerializer(stringSerializer);

        template.afterPropertiesSet();

        return template;
    }
}