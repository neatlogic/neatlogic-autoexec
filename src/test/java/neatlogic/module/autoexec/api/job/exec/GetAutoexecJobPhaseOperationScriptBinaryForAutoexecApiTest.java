package neatlogic.module.autoexec.api.job.exec;

import com.alibaba.fastjson.JSONObject;
import neatlogic.framework.autoexec.dao.mapper.AutoexecCatalogMapper;
import neatlogic.framework.autoexec.dao.mapper.AutoexecScriptMapper;
import neatlogic.framework.autoexec.dto.script.AutoexecScriptVersionVo;
import neatlogic.framework.autoexec.dto.script.AutoexecScriptVo;
import neatlogic.module.autoexec.service.AutoexecCombopService;
import org.junit.Test;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.util.ReflectionTestUtils;

import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;

/** 验证 Runner 下载脚本时，文件流和 JSON 使用相同的换行规则。 */
public class GetAutoexecJobPhaseOperationScriptBinaryForAutoexecApiTest {

    /** 复现函数定义行末的回车，保留原有 LF、独立回车和脚本中的转义字符。 */
    @Test
    public void normalizesShellLineEndings() throws Exception {
        String source = "main() {\r\n  printf '中文\\r\\n'\n}\r\nmain\r";
        String expected = "main() {\n  printf '中文\\r\\n'\n}\nmain\r";
        for (String parser : List.of("bash", "sh", "ksh", "csh")) {
            assertDownload(parser, source, expected);
        }
    }

    /** 其他解释器和未知类型保持原始文本。 */
    @Test
    public void preservesOtherParsers() throws Exception {
        for (String parser : List.of("cmd", "powershell", "python", "custom")) {
            assertDownload(parser, "first\r\nsecond\n", "first\r\nsecond\n");
        }
    }

    /** 使用内存中的脚本版本分别请求默认文件流和显式 JSON 响应。 */
    private void assertDownload(String parser, String source, String expected) throws Exception {
        AutoexecScriptVo script = new AutoexecScriptVo();
        script.setId(1L);
        script.setName("test_script");
        AutoexecScriptVersionVo version = new AutoexecScriptVersionVo();
        version.setId(2L);
        version.setScriptId(script.getId());
        version.setParser(parser);
        version.setUseLib(List.of());

        GetAutoexecJobPhaseOperationScriptBinaryForAutoexecApi api = new GetAutoexecJobPhaseOperationScriptBinaryForAutoexecApi();
        ClassLoader loader = getClass().getClassLoader();
        ReflectionTestUtils.setField(api, "autoexecScriptMapper", Proxy.newProxyInstance(loader,
                new Class<?>[]{AutoexecScriptMapper.class}, (proxy, method, args) -> switch (method.getName()) {
                    case "toString" -> "AutoexecScriptMapper";
                    case "getScriptBaseInfoById" -> script;
                    case "getActiveVersionWithUseLibsByScriptId" -> version;
                    case "getScriptVersionIdListByLibScriptId" -> List.of();
                    default -> throw new AssertionError(method.getName());
                }));
        ReflectionTestUtils.setField(api, "autoexecCatalogMapper", Proxy.newProxyInstance(loader,
                new Class<?>[]{AutoexecCatalogMapper.class}, (proxy, method, args) -> null));
        ReflectionTestUtils.setField(api, "autoexecCombopService", Proxy.newProxyInstance(loader,
                new Class<?>[]{AutoexecCombopService.class}, (proxy, method, args) -> source));

        JSONObject request = new JSONObject().fluentPut("scriptId", script.getId());
        MockHttpServletResponse response = new MockHttpServletResponse();
        api.myDoService(request, null, response);
        assertArrayEquals(parser, expected.getBytes(StandardCharsets.UTF_8), response.getContentAsByteArray());

        request.put("acceptStream", false);
        JSONObject result = (JSONObject) api.myDoService(request, null, new MockHttpServletResponse());
        assertEquals(parser, expected, result.getString("script"));
    }
}
