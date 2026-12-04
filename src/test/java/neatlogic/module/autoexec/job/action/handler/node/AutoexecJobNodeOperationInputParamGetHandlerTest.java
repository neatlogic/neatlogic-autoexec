package neatlogic.module.autoexec.job.action.handler.node;

import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import neatlogic.framework.autoexec.constvalue.CombopOperationType;
import neatlogic.framework.autoexec.constvalue.ParamMode;
import neatlogic.framework.autoexec.dao.mapper.AutoexecScriptMapper;
import neatlogic.framework.autoexec.dao.mapper.AutoexecToolMapper;
import neatlogic.framework.autoexec.dto.AutoexecOperationVo;
import neatlogic.framework.autoexec.dto.AutoexecParamVo;
import neatlogic.framework.autoexec.dto.job.AutoexecJobPhaseOperationVo;
import neatlogic.framework.autoexec.dto.script.AutoexecScriptArgumentVo;
import neatlogic.framework.autoexec.dto.script.AutoexecScriptVersionParamVo;
import neatlogic.framework.autoexec.dto.script.AutoexecScriptVersionVo;
import org.junit.Test;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.util.List;

import static org.junit.Assert.assertEquals;

/** 验证阶段控制台把实际运行值与每个作业操作的参数定义关联。 */
public class AutoexecJobNodeOperationInputParamGetHandlerTest {
    /** 同一阶段上的草稿和历史版本各用自己的普通入参和自由参数定义。 */
    @Test
    public void displaysBothInputTypesForEachRecordedScriptVersion() {
        AutoexecJobPhaseOperationVo draft = operation(11L, 100L, 201L, CombopOperationType.SCRIPT, "echo");
        AutoexecJobPhaseOperationVo historical = operation(12L, 100L, 202L, CombopOperationType.SCRIPT, "echo");
        AutoexecJobPhaseOperationVo tool = operation(13L, 201L, null, CombopOperationType.TOOL, "native/echo");
        AutoexecJobPhaseOperationVo unversioned = operation(14L, 100L, null, CombopOperationType.SCRIPT, "echo");
        AutoexecScriptVersionVo draftVersion = version(201L, "draft_message", "草稿自由参数");
        AutoexecScriptVersionVo historicalVersion = version(202L, "old_message", "历史自由参数");
        AutoexecScriptMapper scripts = proxy(AutoexecScriptMapper.class, (proxy, method, args) -> {
            assertEquals(List.of(201L, 202L), args[0]);
            switch (method.getName()) {
                case "getVersionIncludeParamByVersionIdList":
                case "getVersionIncludeArgumentByVersionIdList":
                    return List.of(draftVersion, historicalVersion);
                default:
                    throw new AssertionError(method.getName());
            }
        });
        AutoexecOperationVo toolDefinition = new AutoexecOperationVo();
        toolDefinition.setId(201L);
        toolDefinition.setInputParamList(List.of(param("tool_message")));
        AutoexecParamVo toolArgument = new AutoexecParamVo();
        toolArgument.setName("工具自由参数");
        toolDefinition.setArgument(toolArgument);
        AutoexecToolMapper tools = proxy(AutoexecToolMapper.class, (proxy, method, args) -> {
            assertEquals("getAutoexecOperationListByIdList", method.getName());
            assertEquals(List.of(201L), args[0]);
            return List.of(toolDefinition);
        });
        JSONObject runnerInput = new JSONObject()
                .fluentPut("echo_11", runnerValues("draft_message", "draft value", "draft argument"))
                .fluentPut("echo_12", runnerValues("old_message", "old value", "old argument"))
                .fluentPut("native/echo_13", runnerValues("tool_message", "tool value", "tool argument"));

        JSONArray result = new TestHandler().buildWithMappers(scripts, tools, List.of(draft, historical, tool, unversioned), runnerInput);

        assertEquals(3, result.size());
        assertInput(result.getJSONObject(0), "draft_message", "draft value", "草稿自由参数", "draft argument");
        assertInput(result.getJSONObject(1), "old_message", "old value", "历史自由参数", "old argument");
        assertInput(result.getJSONObject(2), "tool_message", "tool value", "工具自由参数", "tool argument");
    }

    /** 构造记录了脚本版本的作业阶段操作。 */
    private AutoexecJobPhaseOperationVo operation(long id, long operationId, Long versionId, CombopOperationType type, String name) {
        AutoexecJobPhaseOperationVo operation = new AutoexecJobPhaseOperationVo();
        operation.setId(id);
        operation.setOperationId(operationId);
        operation.setVersionId(versionId);
        operation.setType(type.getValue());
        operation.setName(name);
        return operation;
    }

    /** 构造包含普通入参、出参和自由参数的脚本版本定义。 */
    private AutoexecScriptVersionVo version(long id, String inputKey, String argumentName) {
        AutoexecScriptVersionVo version = new AutoexecScriptVersionVo();
        version.setId(id);
        AutoexecScriptVersionParamVo outputParam = param("output_only");
        outputParam.setMode(ParamMode.OUTPUT.getValue());
        version.setParamList(List.of(param(inputKey), outputParam));
        AutoexecScriptArgumentVo argument = new AutoexecScriptArgumentVo();
        argument.setName(argumentName);
        version.setArgument(argument);
        return version;
    }

    /** 构造一个文本输入参数定义。 */
    private AutoexecScriptVersionParamVo param(String key) {
        AutoexecScriptVersionParamVo param = new AutoexecScriptVersionParamVo();
        param.setKey(key);
        param.setMode(ParamMode.INPUT.getValue());
        param.setType("text");
        param.setSort(0);
        return param;
    }

    /** 构造 Runner 为单个操作返回的普通入参和自由参数值。 */
    private JSONObject runnerValues(String key, String value, String argument) {
        JSONArray arguments = new JSONArray();
        arguments.add(new JSONObject().fluentPut("value", argument));
        return new JSONObject()
                .fluentPut("options", new JSONObject().fluentPut(key, value))
                .fluentPut("arguments", arguments);
    }

    /** 校验定义和运行值，并确认输出参数没有进入输入列表。 */
    private void assertInput(JSONObject operation, String key, String value, String argumentName, String argumentValue) {
        JSONArray params = operation.getJSONArray("paramList");
        assertEquals(1, params.size());
        assertEquals(key, params.getJSONObject(0).getString("key"));
        assertEquals(value, params.getJSONObject(0).getString("value"));
        JSONObject argument = operation.getJSONObject("argument");
        assertEquals(argumentName, argument.getString("name"));
        assertEquals(argumentValue, argument.getJSONArray("valueList").getString(0));
    }

    /** 创建 Mapper 替身，避免连接实际数据库。 */
    private <T> T proxy(Class<T> type, InvocationHandler handler) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, handler));
    }

    /** 临时替换 Handler 使用的 Mapper，测试完成后恢复原实例。 */
    private static class TestHandler extends AutoexecJobNodeOperationInputParamGetHandler {
        /** 执行阶段入参组装并恢复共享 Mapper。 */
        JSONArray buildWithMappers(AutoexecScriptMapper scripts, AutoexecToolMapper tools,
                                   List<AutoexecJobPhaseOperationVo> operations, JSONObject runnerInput) {
            AutoexecScriptMapper previousScripts = autoexecScriptMapper;
            AutoexecToolMapper previousTools = autoexecToolMapper;
            try {
                autoexecScriptMapper = scripts;
                autoexecToolMapper = tools;
                return buildOperationInputParams(operations, runnerInput);
            } finally {
                autoexecScriptMapper = previousScripts;
                autoexecToolMapper = previousTools;
            }
        }
    }
}
