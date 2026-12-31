package neatlogic.module.autoexec.dao.mapper;

import neatlogic.framework.autoexec.dao.mapper.AutoexecScriptMapper;
import neatlogic.framework.autoexec.dto.script.AutoexecScriptVersionVo;
import neatlogic.framework.autoexec.dto.script.AutoexecScriptVo;
import neatlogic.framework.dao.plugin.CompressHandler;
import neatlogic.framework.common.config.Config;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.junit.Assume;
import org.junit.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ScriptUtils;

import java.sql.Connection;
import java.sql.Statement;
import java.util.UUID;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/** 在独立 MySQL 库中执行真实升级与 Mapper，版本表刻意不提供操作类型字段。 */
public class AutoexecScriptActionTypeDatabaseTest {
    /** 验证存量默认值、基本信息独立修改、切换版本与重新读取。 */
    @Test public void actionTypeBelongsToScript() throws Exception {
        Assume.assumeTrue(Boolean.parseBoolean(System.getenv("NEATLOGIC_TEST_MYSQL_ENABLED")));
        String url = System.getenv("NEATLOGIC_TEST_MYSQL_URL");
        assertTrue(url != null && url.matches("jdbc:mysql://[^/?@#]+/([?].*)?"));
        var source = new DriverManagerDataSource(url, System.getenv("NEATLOGIC_TEST_MYSQL_USER"),
                System.getenv("NEATLOGIC_TEST_MYSQL_PASSWORD"));
        String database = "nl_script_test_" + UUID.randomUUID().toString().replace("-", "");
        // 独立运行 Mapper 时不启动平台配置加载器，结束后恢复原压缩开关。
        var gzip = Config.class.getDeclaredField("ENABLE_GZIP");
        gzip.setAccessible(true);
        Object original = gzip.get(null);
        gzip.set(null, false);
        try (Connection admin = source.getConnection(); Statement ddl = admin.createStatement()) {
            ddl.execute("CREATE DATABASE " + database + " DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci");
            source.setUrl(url.replaceFirst("/(?=\\?|$)", "/" + database));
            try (Connection connection = source.getConnection(); Statement sql = connection.createStatement()) {
                sql.execute("CREATE TABLE autoexec_script (id BIGINT PRIMARY KEY, name VARCHAR(50), type_id BIGINT,"
                        + " catalog_id BIGINT, risk_id BIGINT, customtemplate_id BIGINT, exec_mode VARCHAR(30),"
                        + " description BLOB, default_profile_id BIGINT, is_lib INT, fcu VARCHAR(64), fcd DATETIME)");
                sql.execute("CREATE TABLE autoexec_tool (id BIGINT PRIMARY KEY)");
                sql.execute("CREATE TABLE autoexec_script_version (id BIGINT PRIMARY KEY, script_id BIGINT, title VARCHAR(50),"
                        + " version INT, encoding VARCHAR(20), parser VARCHAR(20), package_file_id BIGINT, status VARCHAR(20),"
                        + " reviewer VARCHAR(64), is_active INT, lcd DATETIME, lcu VARCHAR(64))");
                for (String table : new String[]{"catalog", "type", "risk", "profile", "customtemplate"}) {
                    sql.execute("CREATE TABLE autoexec_" + table + " (id BIGINT PRIMARY KEY, name VARCHAR(50), upward_name_path VARCHAR(50))");
                }
                sql.execute("INSERT INTO autoexec_script(id) VALUES (1)");
                ScriptUtils.executeSqlScript(connection, new ClassPathResource(
                        "neatlogic/resources/autoexec/changelog/2026-12-29/neatlogic_tenant.sql"));
                sql.execute("INSERT INTO autoexec_script_version(id,script_id,is_active) VALUES (21,2,1),(22,2,0)");
                var config = new Configuration(new Environment("test", new JdbcTransactionFactory(), source));
                config.getTypeAliasRegistry().registerAlias("CompressHandler", CompressHandler.class);
                config.addMapper(AutoexecScriptMapper.class);
                // 复用已选择测试库的同一连接，不再从实例地址打开 Mapper 连接。
                try (var session = new SqlSessionFactoryBuilder().build(config).openSession(connection)) {
                    var mapper = session.getMapper(AutoexecScriptMapper.class);
                    assertEquals("autoexec", mapper.getScriptBaseInfoById(1L).getToolActionType());
                    var script = new AutoexecScriptVo();
                    script.setId(2L);
                    script.setName("probe");
                    script.setToolActionType("readonly");
                    mapper.insertScript(script);
                    assertEquals("readonly", mapper.getScriptBaseInfoById(2L).getToolActionType());
                    assertEquals(Long.valueOf(21L), mapper.getActiveVersionByScriptId(2L).getId());
                    var change = new AutoexecScriptVersionVo();
                    change.setId(21L);
                    change.setIsActive(0);
                    mapper.updateScriptVersionIsActive(change);
                    change.setId(22L);
                    change.setIsActive(1);
                    mapper.updateScriptVersionIsActive(change);
                    assertEquals("readonly", mapper.getScriptLockById(2L).getToolActionType());
                    script.setToolActionType("autoexec");
                    mapper.updateScriptBaseInfo(script);
                    assertEquals("autoexec", mapper.getScriptBaseInfoById(2L).getToolActionType());
                    assertEquals(Long.valueOf(22L), mapper.getActiveVersionByScriptId(2L).getId());
                }
            } finally {
                // 仅清理本次随机创建的测试库。
                ddl.execute("DROP DATABASE " + database);
            }
        } finally {
            gzip.set(null, original);
        }
    }
}
