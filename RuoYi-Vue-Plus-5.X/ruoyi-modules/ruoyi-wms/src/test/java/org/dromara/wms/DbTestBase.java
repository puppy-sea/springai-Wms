package org.dromara.wms;

import com.baomidou.mybatisplus.core.config.GlobalConfig;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.handlers.MetaObjectHandler;
import com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import org.apache.ibatis.reflection.MetaObject;
import org.apache.ibatis.session.SqlSessionFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Date;

/**
 * DB 单测基类 (手动建 MyBatis-Plus 会话, 不起 Spring 全量上下文, 避免拉起 Sa-Token/租户插件)
 * <p>
 * 连接参数从系统属性读取, 不在代码中硬编码凭据:
 * <ul>
 *   <li>-Dtest.db.url</li>
 *   <li>-Dtest.db.user</li>
 *   <li>-Dtest.db.password</li>
 * </ul>
 *
 * @author wms-ai
 */
@Tag("local")
public abstract class DbTestBase {

    protected static HikariDataSource dataSource;
    protected static SqlSessionFactory sqlSessionFactory;
    protected static SqlSessionTemplate template;

    @BeforeAll
    public static void initDb() throws Exception {
        HikariConfig hc = new HikariConfig();
        hc.setJdbcUrl(System.getProperty("test.db.url",
            "jdbc:mysql://127.0.0.1:13306/monitor-admin?useUnicode=true&characterEncoding=utf8&serverTimezone=GMT%2B8&allowPublicKeyRetrieval=true&nullCatalogMeansCurrent=true"));
        hc.setUsername(System.getProperty("test.db.user", "root"));
        hc.setPassword(System.getProperty("test.db.password", ""));
        hc.setDriverClassName("com.mysql.cj.jdbc.Driver");
        hc.setMaximumPoolSize(4);
        dataSource = new HikariDataSource(hc);

        MybatisSqlSessionFactoryBean fb = new MybatisSqlSessionFactoryBean();
        fb.setDataSource(dataSource);
        MybatisConfiguration cfg = new MybatisConfiguration();
        cfg.setMapUnderscoreToCamelCase(true);
        fb.setConfiguration(cfg);
        fb.setMapperLocations(new PathMatchingResourcePatternResolver()
            .getResources("classpath*:mapper/**/*Mapper.xml"));
        // 测试用 MetaObjectHandler 填充审计字段 (生产由 ruoyi-common-mybatis 的 handler + LoginHelper 填)
        GlobalConfig gc = new GlobalConfig();
        gc.setDbConfig(new GlobalConfig.DbConfig());
        gc.setMetaObjectHandler(new MetaObjectHandler() {
            @Override
            public void insertFill(MetaObject mo) {
                Date now = new Date();
                strictInsertFill(mo, "createTime", Date.class, now);
                strictInsertFill(mo, "updateTime", Date.class, now);
                strictInsertFill(mo, "createBy", Long.class, 1L);
                strictInsertFill(mo, "updateBy", Long.class, 1L);
            }
            @Override
            public void updateFill(MetaObject mo) {
                strictUpdateFill(mo, "updateTime", Date.class, new Date());
                strictUpdateFill(mo, "updateBy", Long.class, 1L);
            }
        });
        fb.setGlobalConfig(gc);
        sqlSessionFactory = fb.getObject();
        // 注册所有 mapper 接口 (无 XML 的 mapper 不会随 namespace 注册, 需显式 addMapper 才能用 BaseMapperPlus 方法)
        org.apache.ibatis.session.Configuration mbConfig = sqlSessionFactory.getConfiguration();
        mbConfig.addMapper(org.dromara.wms.mapper.WmsStockReservationMapper.class);
        mbConfig.addMapper(org.dromara.wms.mapper.WmsOutboundOrderMapper.class);
        mbConfig.addMapper(org.dromara.wms.mapper.WmsOutboundOrderItemMapper.class);
        mbConfig.addMapper(org.dromara.wms.mapper.WmsInventoryMapper.class);
        mbConfig.addMapper(org.dromara.wms.mapper.WmsInventoryFlowMapper.class);
        mbConfig.addMapper(org.dromara.wms.mapper.WmsIdempotentLogMapper.class);
        mbConfig.addMapper(org.dromara.wms.mapper.WmsInventoryCompensateMapper.class);
        mbConfig.addMapper(org.dromara.wms.mapper.WmsDiffOrderMapper.class);
        // 用 SqlSessionTemplate 以获得 Spring 异常翻译 (DuplicateKey 等),
        // 与生产环境 SqlSessionTemplate 行为一致
        template = new SqlSessionTemplate(sqlSessionFactory);
    }

    @AfterAll
    public static void closeDb() {
        // SqlSessionTemplate 不允许手动 close (Spring 管理), 仅关数据源
        if (dataSource != null) {
            dataSource.close();
        }
    }

    /**
     * 物理删除 (绕过 @TableLogic 的逻辑删除, 供测试清理用)
     */
    protected void physicalDelete(String sql) {
        try (Connection con = dataSource.getConnection();
             Statement st = con.createStatement()) {
            st.execute(sql);
        } catch (SQLException e) {
            throw new RuntimeException("物理删除失败: " + sql, e);
        }
    }

    protected static <M> M mapper(Class<M> mapperClass) {
        return template.getMapper(mapperClass);
    }
    protected DataSource ds() {
        return dataSource;
    }
}
