package neatlogic.module.autoexec.dependency;

import com.alibaba.fastjson.JSONObject;
import neatlogic.framework.asynchronization.threadlocal.TenantContext;
import neatlogic.framework.autoexec.dao.mapper.AutoexecCombopMapper;
import neatlogic.framework.autoexec.dto.combop.AutoexecCombopVersionVo;
import neatlogic.framework.autoexec.dto.combop.AutoexecCombopVo;
import neatlogic.framework.dependency.dto.DependencyInfoVo;
import neatlogic.framework.dependency.dto.DependencyVo;
import neatlogic.module.autoexec.dao.mapper.AutoexecCombopVersionMapper;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.lang.reflect.Proxy;

import static org.junit.Assert.*;

public class AutoexecScript2CombopPhaseOperationDependencyHandlerTest {
    private final AutoexecScript2CombopPhaseOperationDependencyHandler handler =
            new AutoexecScript2CombopPhaseOperationDependencyHandler();

    @Before
    public void setUp() {
        TenantContext.init("test");
        handler.setGroupName("autoexec");
        AutoexecCombopVo combop = new AutoexecCombopVo();
        combop.setId(1L);
        combop.setName("combop");
        AutoexecCombopVersionVo version = new AutoexecCombopVersionVo();
        version.setCombopId(1L);
        version.setId(2L);
        version.setVersion(1);
        version.setName("v1");
        // 同一脚本出现在多个位置，必须按引用记录中的节点 ID 区分。
        version.setConfigStr("""
                {"combopPhaseList":[{"id":3,"name":"phase","config":{"phaseOperationList":[
                  {"id":10,"operationType":"script","operationId":42,"operationName":"top"},
                  {"id":11,"config":{
                    "ifList":[null,{"id":12,"operationType":"script","operationId":42,"operationName":"if"}],
                    "elseList":[
                      {"id":13,"operationType":"script","operationId":42,"operationName":"else"},
                      {"id":14,"config":{"operations":[
                        {"id":15,"operationType":"script","operationId":42,"operationName":"loop"},
                        {"id":16,"operationType":"tool","operationId":42},
                        {"id":17,"operationType":"script","operationId":43}
                      ]}}
                    ]
                  }}
                ]}}]}
                """);
        ReflectionTestUtils.setField(handler, "autoexecCombopVersionMapper",
                mapper(AutoexecCombopVersionMapper.class, "getAutoexecCombopVersionById", 2L, version));
        ReflectionTestUtils.setField(handler, "autoexecCombopMapper",
                mapper(AutoexecCombopMapper.class, "getAutoexecCombopById", 1L, combop));
    }

    private static <T> T mapper(Class<T> type, String query, Long id, Object result) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, (proxy, method, args) -> {
            if ("toString".equals(method.getName())) {
                return type.getSimpleName();
            }
            if (!query.equals(method.getName())) {
                throw new AssertionError(method);
            }
            return id.equals(args[0]) ? result : null;
        }));
    }

    @After
    public void tearDown() {
        TenantContext.get().release();
    }

    private DependencyInfoVo parse(long phaseId, long nodeId) {
        JSONObject config = new JSONObject();
        config.put("versionId", 2L);
        config.put("phaseId", phaseId);
        return handler.parse(new DependencyVo("42", handler.getHandler(), Long.toString(nodeId), config));
    }

    private void assertReference(long nodeId, String name) {
        DependencyInfoVo info = parse(3L, nodeId);
        assertNotNull("Missing reference to " + name, info);
        assertEquals(nodeId, info.getValue());
        assertTrue(info.getPath().contains("<span>" + name + "</span>"));
        assertEquals("/test/autoexec.html#/action-detail?id=1&versionId=2", info.getUrl());
    }

    @Test
    public void resolvesTopLevelScript() {
        assertReference(10L, "top");
    }

    @Test
    public void resolvesBothConditionalBranches() {
        assertReference(12L, "if");
        assertReference(13L, "else");
    }

    @Test
    public void resolvesLoopInsideConditionalBranch() {
        assertReference(15L, "loop");
    }

    @Test
    public void rejectsUnrelatedReferences() {
        assertNull(parse(4L, 15L));
        assertNull(parse(3L, 16L));
        assertNull(parse(3L, 17L));
        assertNull(parse(3L, 99L));
    }
}
