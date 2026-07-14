package org.dromara.wms.job;

import com.baomidou.lock.LockTemplate;
import com.baomidou.lock.executor.RedissonLockExecutor;
import org.dromara.wms.DbTestBase;
import org.dromara.wms.redis.InventoryLuaExecutor;
import org.dromara.wms.service.InventoryReservationService;
import org.dromara.wms.service.impl.IdempotentServiceImpl;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.redisson.Redisson;
import org.redisson.api.RBucket;
import org.redisson.api.RedissonClient;
import org.redisson.client.codec.StringCodec;
import org.redisson.config.Config;

import java.util.List;

/**
 * Job 测试基座 (Redis + DB + Lua + Service 装配)
 *
 * @author wms-ai
 */
@Tag("local")
public abstract class WmsJobTestBase extends DbTestBase {

    protected static RedissonClient redisson;
    protected static InventoryLuaExecutor luaExecutor;
    protected static LockTemplate lockTemplate;
    protected static InventoryReservationService reservationService;

    @BeforeAll
    public static void initJobs() {
        Config cfg = new Config();
        String pwd = System.getProperty("test.redis.password", "");
        var single = cfg.useSingleServer().setAddress("redis://127.0.0.1:6379");
        if (pwd != null && !pwd.isEmpty()) {
            single.setPassword(pwd);
        }
        redisson = Redisson.create(cfg);
        luaExecutor = new InventoryLuaExecutor(redisson, null);
        luaExecutor.init();

        RedissonLockExecutor executor = new RedissonLockExecutor(redisson);
        lockTemplate = new LockTemplate();
        lockTemplate.setExecutors(List.of(executor));
        lockTemplate.setProperties(new com.baomidou.lock.spring.boot.autoconfigure.Lock4jProperties());
        try {
            lockTemplate.afterPropertiesSet();
        } catch (Exception e) {
            throw new RuntimeException(e);
        }

        var txManager = new org.springframework.jdbc.datasource.DataSourceTransactionManager(dataSource);
        IdempotentServiceImpl idem = new IdempotentServiceImpl(
            mapper(org.dromara.wms.mapper.WmsIdempotentLogMapper.class), redisson);
        reservationService = new org.dromara.wms.service.impl.InventoryReservationServiceImpl(
            idem, luaExecutor, lockTemplate, txManager,
            mapper(org.dromara.wms.mapper.WmsStockReservationMapper.class),
            mapper(org.dromara.wms.mapper.WmsOutboundOrderMapper.class),
            mapper(org.dromara.wms.mapper.WmsOutboundOrderItemMapper.class),
            mapper(org.dromara.wms.mapper.WmsInventoryFlowMapper.class),
            mapper(org.dromara.wms.mapper.WmsInventoryCompensateMapper.class));
    }

    @AfterAll
    public static void closeJobs() {
        if (redisson != null) {
            redisson.shutdown();
        }
    }

    protected RBucket<String> bucket(String key) {
        return redisson.getBucket(key, StringCodec.INSTANCE);
    }
}
