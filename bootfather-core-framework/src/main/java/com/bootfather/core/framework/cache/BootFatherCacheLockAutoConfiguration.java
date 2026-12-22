package com.bootfather.core.framework.cache;

import com.bootfather.core.framework.lock.DistributedLockService;
import com.bootfather.core.framework.lock.LocalFallbackLockService;
import com.bootfather.core.framework.lock.RedissonDistributedLockService;
import java.time.Duration;
import org.redisson.Redisson;
import org.redisson.api.RedissonClient;
import org.redisson.config.Config;
import org.redisson.config.SingleServerConfig;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import tools.jackson.databind.ObjectMapper;

/**
 * Redisson 4.x 客户端、分布式锁与多级缓存自动装配。
 */
@AutoConfiguration
@EnableConfigurationProperties(BootFatherRedisProperties.class)
public class BootFatherCacheLockAutoConfiguration {

    @Bean(destroyMethod = "shutdown")
    @ConditionalOnMissingBean(RedissonClient.class)
    @ConditionalOnProperty(prefix = "bootfather.redis", name = "enabled", havingValue = "true")
    public RedissonClient redissonClient(BootFatherRedisProperties props) {
        Config config = new Config();
        SingleServerConfig single = config.useSingleServer()
                .setAddress(props.getAddress())
                .setDatabase(props.getDatabase())
                .setConnectTimeout(props.getConnectTimeoutMs())
                .setConnectionMinimumIdleSize(2)
                .setConnectionPoolSize(16);
        if (props.getPassword() != null && !props.getPassword().isBlank()) {
            single.setPassword(props.getPassword());
        }
        return Redisson.create(config);
    }

    @Bean
    @ConditionalOnMissingBean(DistributedLockService.class)
    public DistributedLockService distributedLockService(
            ObjectProvider<RedissonClient> redissonProvider,
            BootFatherRedisProperties props) {
        RedissonClient client = redissonProvider.getIfAvailable();
        if (client != null) {
            return new RedissonDistributedLockService(client, props.getKeyPrefix());
        }
        return new LocalFallbackLockService();
    }

    @Bean
    @ConditionalOnMissingBean(MultiLevelCacheService.class)
    public MultiLevelCacheService multiLevelCacheService(
            ObjectProvider<RedissonClient> redissonProvider,
            ObjectProvider<ObjectMapper> objectMapperProvider,
            BootFatherRedisProperties props) {
        ObjectMapper mapper = objectMapperProvider.getIfAvailable(ObjectMapper::new);
        return new MultiLevelCacheService(
                redissonProvider.getIfAvailable(),
                mapper,
                props.getKeyPrefix(),
                props.getL1MaxEntries(),
                Duration.ofSeconds(props.getL1TtlSeconds()));
    }
}
