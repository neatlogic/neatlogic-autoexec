package neatlogic.module.autoexec.api.job.action;

import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONObject;
import neatlogic.framework.asynchronization.threadlocal.TenantContext;
import neatlogic.framework.asynchronization.threadlocal.UserContext;
import neatlogic.framework.auth.core.AuthAction;
import neatlogic.framework.auth.core.AuthActionChecker;
import neatlogic.framework.autoexec.auth.AUTOEXEC_SCRIPT_MODIFY;
import neatlogic.framework.autoexec.dao.mapper.AutoexecJobMapper;
import neatlogic.framework.autoexec.dao.mapper.AutoexecScriptMapper;
import neatlogic.framework.autoexec.dao.mapper.AutoexecToolMapper;
import neatlogic.framework.autoexec.dto.AutoexecToolVo;
import neatlogic.framework.autoexec.dto.script.AutoexecScriptVersionVo;
import neatlogic.framework.autoexec.dto.script.AutoexecScriptVo;
import neatlogic.framework.cmdb.crossover.IResourceCenterResourceCrossoverService;
import neatlogic.framework.cmdb.dto.resourcecenter.ResourceVo;
import neatlogic.framework.cmdb.dto.tag.TagVo;
import neatlogic.framework.crossover.CrossoverServiceFactory;
import neatlogic.framework.crossover.ICrossoverService;
import neatlogic.framework.dao.mapper.UserMapper;
import neatlogic.framework.dto.UserAuthVo;
import neatlogic.framework.exception.core.ApiRuntimeException;
import neatlogic.framework.exception.type.ParamIrregularException;
import neatlogic.framework.exception.type.PermissionDeniedException;
import neatlogic.framework.restful.dto.ApiVo;
import neatlogic.framework.util.$;
import neatlogic.module.autoexec.service.AutoexecJobService;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.*;

/** 从创建入口验证两个测试来源，禁止校验失败的请求触碰历史作业。 */
public class CreateAutoexecJobFromOperationApiTest {
    private final CreateAutoexecJobFromOperationApi api = new CreateAutoexecJobFromOperationApi();
    private final AutoexecToolVo tool = new AutoexecToolVo();
    private final AutoexecScriptVo script = new AutoexecScriptVo();
    private final UserContext previousUser = UserContext.get();
    private UserMapper previousMapper;
    private Map<Class<? extends ICrossoverService>, ICrossoverService> registry;
    private ICrossoverService previousService;
    private String auth = "AUTOEXEC_SCRIPT_MODIFY";
    private boolean checkedHistory;
    private final RuntimeException stopAtSave = new RuntimeException("stop at save");

    /** 使用当前用户的模拟权限和 CMDB 资源，不连接数据库或启动实际作业。 */
    @Before
    @SuppressWarnings("unchecked")
    public void setup() throws Exception {
        Field mapper = AuthActionChecker.class.getDeclaredField("userMapper");
        mapper.setAccessible(true);
        previousMapper = (UserMapper) mapper.get(null);
        UserContext.init((UserContext) null).setUserUuid("tester");
        new AuthActionChecker().setUserMapper(stub(UserMapper.class, (proxy, method, args) -> {
            assertEquals("searchUserAllAuthByUserAuth", method.getName());
            return List.of(new UserAuthVo("tester", auth));
        }));

        // 资源 1 有多个标签，2 是非测试节点，3 只有残留的标签关联，4 没有标签。
        Field field = CrossoverServiceFactory.class.getDeclaredField("apiMap");
        field.setAccessible(true);
        registry = (Map<Class<? extends ICrossoverService>, ICrossoverService>) field.get(null);
        previousService = registry.put(IResourceCenterResourceCrossoverService.class,
                stub(IResourceCenterResourceCrossoverService.class, (proxy, method, args) -> switch (method.getName()) {
                    case "getResourceListByIdList" -> ((List<Long>) args[0]).stream().filter(id -> id != 3L).map(id -> {
                        ResourceVo resource = new ResourceVo();
                        resource.setId(id);
                        return resource;
                    }).toList();
                    case "getResourceTagByResourceIdList" -> Map.of(1L, List.of(new TagVo("linux"), new TagVo("test")),
                            2L, List.of(new TagVo("production")), 3L, List.of(new TagVo("test")), 5L, List.of(new TagVo("test")));
                    default -> throw new AssertionError(method.getName());
                }));

        // 工具使用工具 ID，自定义工具使用版本 ID，均从服务端记录读取执行方式。
        tool.setId(10L);
        tool.setName("test_tool");
        tool.setExecMode("target");
        api.toolMapper = stub(AutoexecToolMapper.class, (proxy, method, args) -> tool);
        script.setId(20L);
        script.setName("test_script");
        script.setExecMode("runner_target");
        AutoexecScriptVersionVo version = new AutoexecScriptVersionVo();
        version.setId(10L);
        version.setScriptId(20L);
        api.scriptMapper = stub(AutoexecScriptMapper.class, (proxy, method, args) -> switch (method.getName()) {
            case "getVersionByVersionId" -> version;
            case "getScriptBaseInfoById", "getScriptByVersionId" -> script;
            case "getParamListByVersionId" -> List.of();
            default -> throw new AssertionError(method.getName());
        });
        // 记录历史检查并在首次保存时中止，确保测试不会下发作业。
        api.autoexecJobMapper = stub(AutoexecJobMapper.class, (proxy, method, args) -> {
            assertEquals("getJobLockByOperationId", method.getName());
            checkedHistory = true;
            return null;
        });
        api.autoexecJobService = stub(AutoexecJobService.class, (proxy, method, args) -> {
            assertEquals("saveAutoexecCombopJob", method.getName());
            throw stopAtSave;
        });
    }

    /** 恢复全局服务和用户上下文，避免影响同一进程内的其他用例。 */
    @After
    public void cleanup() {
        new AuthActionChecker().setUserMapper(previousMapper);
        if (registry != null) {
            registry.remove(IResourceCenterResourceCrossoverService.class);
            if (previousService != null) {
                registry.put(IResourceCenterResourceCrossoverService.class, previousService);
            }
        }
        if (previousUser == null) {
            UserContext.get().release();
        } else {
            UserContext.init(previousUser);
        }
    }

    /** 通过框架入口验证注解鉴权，直接调用 myDoService 不会触发权限校验。 */
    @Test
    public void requiresModifyPermission() {
        // 多个权限注解满足其一即可访问，避免追加基础权限放宽限制。
        AuthAction[] actions = CreateAutoexecJobFromOperationApi.class.getAnnotationsByType(AuthAction.class);
        assertEquals(1, actions.length);
        assertEquals(AUTOEXEC_SCRIPT_MODIFY.class, actions[0].action());
        auth = "AUTOEXEC_BASE";
        ApiVo apiVo = new ApiVo();
        apiVo.setToken(api.getToken());
        apiVo.setModuleId("autoexec");
        apiVo.setIsActive(1);
        apiVo.setNeedAudit(0);
        TenantContext previousTenant = TenantContext.get();
        TenantContext.init("test");
        try {
            for (String type : List.of("script", "tool")) {
                JSONObject request = request(type, "{selectNodeList:[{id:1}]}");
                assertThrows(PermissionDeniedException.class, () -> api.doService(apiVo, request, null));
            }
        } finally {
            TenantContext.init(previousTenant);
        }
        assertFalse(checkedHistory);
    }

    /** 即使选择了有效测试节点，库文件也不能创建作业或触碰历史记录。 */
    @Test
    public void rejectsLibraryBeforeHistory() {
        script.setIsLib(1);
        ApiRuntimeException error = assertThrows(ApiRuntimeException.class, () -> create("script", "{selectNodeList:[{id:1}]}"));
        assertEquals($.t("nmar.operate.librarycannottest"), error.getMessage());
        assertFalse(checkedHistory);
    }

    /** 有效目标与非测试、缺失或无标签资源混用时整单拒绝，请求中的标签无效。 */
    @Test
    public void rejectsInvalidTargetsBeforeHistory() {
        for (String type : List.of("script", "tool")) {
            for (long id : List.of(2L, 3L, 4L)) {
                assertThrows(ApiRuntimeException.class, () -> create(type, "{selectNodeList:[{id:1},{id:" + id + ",tagList:[{name:'test'}]}]}"));
            }
            for (String nodes : List.of("{}", "[]", "{selectNodeList:[]}", "{selectNodeList:[{}]}", "{selectNodeList:[null]}")) {
                assertThrows(ParamIrregularException.class, () -> create(type, nodes));
            }
        }
        assertFalse(checkedHistory);
    }

    /** 即使已选择合法节点，也不能混入其他来源。 */
    @Test
    public void rejectsAdditionalSources() {
        for (String source : List.of("filter:{id:1}", "otherFilter:{id:1}", "paramList:['p']", "preOutputList:['p']", "inputNodeList:[{ip:'192.0.2.1'}]")) {
            assertThrows(ApiRuntimeException.class, () -> create("tool", "{selectNodeList:[{id:1}]," + source + "}"));
        }
        assertFalse(checkedHistory);
    }

    /** 所有节点合法时，两种入口均进入原有保存流程。 */
    @Test
    public void acceptsTestNodes() {
        for (String type : List.of("script", "tool")) {
            assertSame(stopAtSave, assertThrows(RuntimeException.class, () -> create(type, "{selectNodeList:[{id:1},{id:5}]}")));
        }
    }

    /** 前端无目标时传空数组，显式提供的目标仍需校验。 */
    @Test
    public void allowsEmptyTargetsOnlyForLocalModes() {
        for (String mode : List.of("runner", "native", "sqlfile")) {
            tool.setExecMode(mode);
            assertThrows(ApiRuntimeException.class, () -> create("tool", "{selectNodeList:[{id:2}]}"));
            assertSame(stopAtSave, assertThrows(RuntimeException.class, () -> create("tool", "[]")));
        }
    }

    /** 故意传入 runner，验证请求无法覆盖实际执行方式。 */
    private JSONObject request(String type, String nodes) {
        JSONObject request = JSON.parseObject("{operationId:10,execMode:'runner',param:{},executeConfig:{executeNodeConfig:" + nodes + "}}");
        request.put("type", type);
        return request;
    }

    /** 已授权后的业务校验直接调用接口实现，避免触发框架的重复提交限制。 */
    private void create(String type, String nodes) throws Exception {
        api.myDoService(request(type, nodes));
    }

    /** 为接口依赖创建轻量替身。 */
    private <T> T stub(Class<T> type, InvocationHandler handler) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, handler));
    }
}
