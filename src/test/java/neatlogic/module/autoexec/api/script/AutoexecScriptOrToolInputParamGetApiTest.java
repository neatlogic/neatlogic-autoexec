package neatlogic.module.autoexec.api.script;

import com.alibaba.fastjson.JSONObject;
import neatlogic.framework.autoexec.constvalue.ParamMode;
import neatlogic.framework.autoexec.dao.mapper.AutoexecScriptMapper;
import neatlogic.framework.autoexec.dao.mapper.AutoexecToolMapper;
import neatlogic.framework.autoexec.dto.AutoexecParamVo;
import neatlogic.framework.autoexec.dto.AutoexecToolVo;
import neatlogic.framework.autoexec.dto.script.AutoexecScriptVersionParamVo;
import neatlogic.framework.autoexec.dto.script.AutoexecScriptVersionVo;
import neatlogic.framework.autoexec.dto.script.AutoexecScriptVo;
import neatlogic.framework.autoexec.exception.AutoexecScriptHasNoActiveVersionException;
import neatlogic.framework.autoexec.exception.AutoexecScriptVersionNotFoundException;
import neatlogic.framework.exception.type.ParamIrregularException;
import neatlogic.module.autoexec.service.AutoexecService;
import org.junit.Test;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.util.List;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;

/** 验证测试入参按指定版本查询，并兼容只传执行对象 ID 的调用。 */
public class AutoexecScriptOrToolInputParamGetApiTest {
    private static final long SCRIPT_ID = 11L;
    private static final long DRAFT_ID = 21L;
    private static final long ACTIVE_ID = 22L;
    private static final long FOREIGN_VERSION_ID = 23L;
    private static final long TOOL_ID = 31L;

    /** 草稿入参优先于激活版，新工具未激活时也可以查询草稿。 */
    @Test
    public void usesDraftParametersWithOrWithoutActiveVersion() throws Exception {
        JSONObject request = request("script", SCRIPT_ID).fluentPut("versionId", DRAFT_ID);
        assertEquals("version_21", firstInputKey(query(api(true), request)));
        assertEquals("version_21", firstInputKey(query(api(false), request)));
    }

    /** execrtool 原有请求读取激活版，并保留原有返回字段。 */
    @Test
    public void keepsActiveVersionLookupAndResponseForExistingCallers() throws Exception {
        JSONObject request = request("script", SCRIPT_ID);
        JSONObject response = query(api(true), request);
        assertEquals("version_22", firstInputKey(response));
        assertEquals(Long.valueOf(SCRIPT_ID), response.getLong("operationId"));
        assertEquals(Long.valueOf(SCRIPT_ID), response.getLong("id"));
        assertEquals(Set.of("id", "operationId", "operationType", "name", "inputParamList"), response.keySet());
        assertThrows(AutoexecScriptHasNoActiveVersionException.class, () -> query(api(false), request));
    }

    /** 指定版本缺失或属于其他脚本时终止查询。 */
    @Test
    public void rejectsMissingOrUnrelatedVersions() throws Exception {
        AutoexecScriptOrToolInputParamGetApi api = api(true);
        JSONObject request = request("script", SCRIPT_ID);
        assertThrows(AutoexecScriptVersionNotFoundException.class, () -> query(api, request.fluentPut("versionId", 999L)));
        assertThrows(ParamIrregularException.class, () -> query(api, request.fluentPut("versionId", FOREIGN_VERSION_ID)));
    }

    /** 普通工具仍按工具 ID 查询入参。 */
    @Test
    public void keepsToolParametersLookup() throws Exception {
        assertEquals("tool_param", firstInputKey(query(api(true), request("tool", TOOL_ID))));
    }

    /** 注入脚本、工具和参数配置的替身，验证 API 实际传给 Mapper 的版本 ID。 */
    private AutoexecScriptOrToolInputParamGetApi api(boolean hasActiveVersion) throws ReflectiveOperationException {
        AutoexecScriptVo script = new AutoexecScriptVo();
        script.setName("test_script");
        AutoexecToolVo tool = new AutoexecToolVo();
        tool.setName("test_tool");
        tool.setInputParamList(List.of(inputParam("tool_param")));

        AutoexecScriptOrToolInputParamGetApi api = new AutoexecScriptOrToolInputParamGetApi();
        inject(api, "autoexecScriptMapper", AutoexecScriptMapper.class, (proxy, method, args) -> switch (method.getName()) {
            case "getScriptBaseInfoById" -> Long.valueOf(SCRIPT_ID).equals(args[0]) ? script : null;
            case "getActiveVersionByScriptId" -> hasActiveVersion ? version(ACTIVE_ID, SCRIPT_ID) : null;
            case "getVersionByVersionId" -> {
                Long versionId = (Long) args[0];
                if (versionId == DRAFT_ID) {
                    yield version(DRAFT_ID, SCRIPT_ID);
                }
                yield versionId == FOREIGN_VERSION_ID ? version(FOREIGN_VERSION_ID, SCRIPT_ID + 1) : null;
            }
            case "getParamListByVersionId" -> List.of(inputParam("version_" + args[0]));
            default -> throw new AssertionError(method.getName());
        });
        inject(api, "autoexecToolMapper", AutoexecToolMapper.class, (proxy, method, args) ->
                "getToolById".equals(method.getName()) && Long.valueOf(TOOL_ID).equals(args[0]) ? tool : null);
        inject(api, "autoexecService", AutoexecService.class, (proxy, method, args) -> null);
        return api;
    }

    /** 为 API 的资源字段注入接口替身。 */
    private void inject(AutoexecScriptOrToolInputParamGetApi api, String fieldName, Class<?> type, InvocationHandler handler) throws ReflectiveOperationException {
        Field field = AutoexecScriptOrToolInputParamGetApi.class.getDeclaredField(fieldName);
        field.setAccessible(true);
        field.set(api, Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, handler));
    }

    /** 构造携带所属脚本 ID 的版本。 */
    private AutoexecScriptVersionVo version(long versionId, long scriptId) {
        AutoexecScriptVersionVo version = new AutoexecScriptVersionVo();
        version.setId(versionId);
        version.setScriptId(scriptId);
        return version;
    }

    /** 构造带有可区分字段名的输入参数。 */
    private AutoexecScriptVersionParamVo inputParam(String key) {
        AutoexecScriptVersionParamVo param = new AutoexecScriptVersionParamVo();
        param.setMode(ParamMode.INPUT.getValue());
        param.setKey(key);
        param.setSort(0);
        return param;
    }

    /** 构造现有调用方发送的执行对象参数。 */
    private JSONObject request(String type, long operationId) {
        return new JSONObject().fluentPut("operationType", type).fluentPut("operationId", operationId);
    }

    /** 调用 API 并读取返回的对象。 */
    private JSONObject query(AutoexecScriptOrToolInputParamGetApi api, JSONObject request) throws Exception {
        return (JSONObject) api.myDoService(request);
    }

    /** 读取 Mapper 返回的首个输入参数名。 */
    private String firstInputKey(JSONObject response) {
        List<?> params = (List<?>) response.get("inputParamList");
        return ((AutoexecParamVo) params.get(0)).getKey();
    }
}
