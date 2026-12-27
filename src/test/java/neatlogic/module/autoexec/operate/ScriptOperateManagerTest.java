package neatlogic.module.autoexec.operate;

import neatlogic.framework.asynchronization.threadlocal.UserContext;
import neatlogic.framework.auth.core.AuthActionChecker;
import neatlogic.framework.autoexec.constvalue.ScriptAndToolOperate;
import neatlogic.framework.autoexec.dao.mapper.AutoexecScriptMapper;
import neatlogic.framework.autoexec.dto.script.AutoexecScriptVo;
import neatlogic.framework.dao.mapper.UserMapper;
import neatlogic.framework.dto.OperateVo;
import neatlogic.framework.dto.UserAuthVo;
import neatlogic.framework.util.$;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;

/** 自定义工具列表的测试按钮只取决于维护权限和库文件标记。 */
public class ScriptOperateManagerTest {
    private final UserContext previousUser = UserContext.get();
    private Field scriptMapperField;
    private Object previousScriptMapper;
    private UserMapper previousUserMapper;
    private List<String> auths;

    /** 模拟普通工具、库文件、已发布的库文件及没有激活版本的库文件。 */
    @Before
    public void setup() throws Exception {
        Field userMapperField = AuthActionChecker.class.getDeclaredField("userMapper");
        userMapperField.setAccessible(true);
        previousUserMapper = (UserMapper) userMapperField.get(null);
        UserContext.init((UserContext) null).setUserUuid("tester");
        new AuthActionChecker().setUserMapper((UserMapper) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[]{UserMapper.class}, (proxy, method, args) -> {
                    assertEquals("searchUserAllAuthByUserAuth", method.getName());
                    return auths.stream().map(auth -> new UserAuthVo("tester", auth)).toList();
                }));

        scriptMapperField = ScriptOperateManager.class.getDeclaredField("autoexecScriptMapper");
        scriptMapperField.setAccessible(true);
        previousScriptMapper = scriptMapperField.get(null);
        scriptMapperField.set(null, Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[]{AutoexecScriptMapper.class}, (proxy, method, args) -> switch (method.getName()) {
                    case "getIsLibScriptIdByScriptIdList" -> List.of(2L, 3L, 4L);
                    case "checkScriptListHasBeenGeneratedToCombop" -> List.of(3L);
                    case "getActiveVersionNumberListByScriptIdList" -> List.of(1L, 2L, 3L).stream().map(id -> {
                        AutoexecScriptVo script = new AutoexecScriptVo();
                        script.setId(id);
                        script.setCurrentVersion(1);
                        return script;
                    }).toList();
                    default -> throw new AssertionError(method.getName());
                }));
    }

    /** 恢复原有 Mapper 和当前用户，避免影响其他测试。 */
    @After
    public void cleanup() throws Exception {
        scriptMapperField.set(null, previousScriptMapper);
        new AuthActionChecker().setUserMapper(previousUserMapper);
        if (previousUser == null) {
            UserContext.get().release();
        } else {
            UserContext.init(previousUser);
        }
    }

    /** 无组合工具新增权限时也要禁用库文件测试，仍允许复制。 */
    @Test
    public void disablesLibraryTestsWithoutCombopPermission() {
        auths = List.of("AUTOEXEC_SCRIPT_MODIFY");
        Map<Long, List<OperateVo>> operations = getOperations();
        assertEquals(Integer.valueOf(0), find(operations.get(1L), ScriptAndToolOperate.TEST).getDisabled());
        assertLibraryDisabled(operations.get(2L));
        assertEquals(Integer.valueOf(0), find(operations.get(2L), ScriptAndToolOperate.COPY).getDisabled());
    }

    /** 各个发布分支都应独立禁用库文件测试，原发布禁用原因保持不变。 */
    @Test
    public void ignoresPublicationStateWhenDisablingLibraryTests() {
        auths = List.of("AUTOEXEC_SCRIPT_MODIFY", "AUTOEXEC_COMBOP_ADD");
        Map<Long, List<OperateVo>> operations = getOperations();
        for (long id : List.of(2L, 3L, 4L)) {
            assertLibraryDisabled(operations.get(id));
        }
        assertEquals($.t("nmar.operate.publishedascombop"), find(operations.get(3L), ScriptAndToolOperate.GENERATETOCOMBOP).getDisabledReason());
        assertEquals($.t("nmar.operate.noactivescriptversion"), find(operations.get(4L), ScriptAndToolOperate.GENERATETOCOMBOP).getDisabledReason());
    }

    /** 没有维护权限时优先提示权限不足，普通工具和库文件均不可测试。 */
    @Test
    public void deniesTestingWithoutModifyPermission() {
        auths = List.of("AUTOEXEC_COMBOP_ADD");
        for (List<OperateVo> operations : getOperations().values()) {
            OperateVo test = find(operations, ScriptAndToolOperate.TEST);
            assertEquals(Integer.valueOf(1), test.getDisabled());
            assertEquals($.t("nmar.operate.permissiondenied"), test.getDisabledReason());
        }
    }

    /** 按列表接口的方式批量获取操作。 */
    private Map<Long, List<OperateVo>> getOperations() {
        return new ScriptOperateManager().new Builder().addScriptId(1L, 2L, 3L, 4L).managerBuild().getOperateListMap();
    }

    /** 检查库文件的按钮状态和提示。 */
    private void assertLibraryDisabled(List<OperateVo> operations) {
        OperateVo test = find(operations, ScriptAndToolOperate.TEST);
        assertEquals(Integer.valueOf(1), test.getDisabled());
        assertEquals($.t("nmar.operate.librarycannottest"), test.getDisabledReason());
    }

    /** 根据操作标识查找按钮，避免依赖列表顺序。 */
    private OperateVo find(List<OperateVo> operations, ScriptAndToolOperate type) {
        return operations.stream().filter(op -> type.getValue().equals(op.getValue())).findFirst().orElseThrow();
    }
}
