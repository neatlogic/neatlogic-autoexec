package neatlogic.module.autoexec.service;

import neatlogic.framework.dao.mapper.runner.RunnerMapper;
import neatlogic.framework.dto.runner.RunnerMapVo;
import neatlogic.framework.exception.runner.RunnerHttpRequestException;
import neatlogic.framework.util.$;
import neatlogic.framework.util.HttpRequestUtil;
import neatlogic.module.autoexec.exception.RunnerHealthNoResponseException;
import org.junit.Before;
import org.junit.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Proxy;

import static org.junit.Assert.*;

/** 模拟健康检查响应，验证错误分类且不改变 Runner 的全局状态。 */
public class AutoexecRunnerHealthTest {
    private final AutoexecJobServiceImpl service = new AutoexecJobServiceImpl();
    private final RunnerMapVo runner = new RunnerMapVo(17L, 23L);

    /** 健康检查只判断本次可用性，访问状态表即视为回归。 */
    @Before
    public void mockMapper() {
        service.runnerMapper = (RunnerMapper) Proxy.newProxyInstance(RunnerMapper.class.getClassLoader(),
                new Class[]{RunnerMapper.class}, (proxy, method, args) -> {
                    fail("健康检查不应调用 RunnerMapper." + method.getName());
                    return null;
                });
    }

    /** 模拟 HttpRequestUtil 保留的响应或本地异常栈，不向实际 Runner 发请求。 */
    private HttpRequestUtil response(int code, String body) throws Exception {
        HttpRequestUtil request = HttpRequestUtil.post("http://localhost/api/rest/health/check");
        Field status = HttpRequestUtil.class.getDeclaredField("responseCode");
        status.setAccessible(true);
        status.setInt(request, code);
        Field content = HttpRequestUtil.class.getDeclaredField(code == 200 ? "result" : "errorResponseBody");
        content.setAccessible(true);
        if (code > 0) content.set(request, body);
        if (code != 200) {
            Field error = HttpRequestUtil.class.getDeclaredField("error");
            error.setAccessible(true);
            error.set(request, body);
        }
        return request;
    }

    /** 已收到 HTTP 响应时，不得将响应正文中的异常名当作本地连接错误。 */
    @Test
    public void distinguishesRunnerResponses() throws Exception {
        service.verifyRunnerHealth(runner, response(200, "{\"Status\":\"OK\"}"));
        String failed = "{\"Status\":\"FAILED\"}";
        String error = "{\"Status\":\"ERROR\",\"Message\":\"java.net.ConnectException: private\"}";
        assertFailure(522, failed, $.t("autoexec.runnerhealth.auth"));
        assertFailure(521, failed, $.t("autoexec.runnerhealth.tenant"));
        assertFailure(521, error, $.t("autoexec.runnerhealth.processing", 521));
        assertFailure(520, "{\"Status\":\"ERROR\",\"UserMessage\":\"Business error\"}", "Business error");
        assertFailure(529, error, $.t("autoexec.runnerhealth.limited"));
        assertFailure(200, "invalid", $.t("autoexec.runnerrequest.invalidresponse"));
    }

    /** 无响应时只依据响应码判断，不解析错误文本，也不推断 Runner 断连。 */
    @Test
    public void reportsNoResponseWithoutUpdatingStatus() throws Exception {
        for (HttpRequestUtil request : new HttpRequestUtil[]{response(0, "java.net.ConnectException: refused"),
                response(0, "timeout"), response(-1, null)}) {
            RunnerHealthNoResponseException failure = assertThrows(RunnerHealthNoResponseException.class,
                    () -> service.verifyRunnerHealth(runner, request));
            assertEquals($.t("autoexec.runnerhealth.noresponse", "17"), failure.getMessage());
        }
    }

    /** 核对调用方可见的原因，确保诊断信息未透传。 */
    private void assertFailure(int code, String body, String reason) {
        RunnerHttpRequestException failure = assertThrows(RunnerHttpRequestException.class,
                () -> service.verifyRunnerHealth(runner, response(code, body)));
        assertEquals($.t("autoexec.runnerhealth.failed", "17", reason), failure.getMessage());
        assertFalse(failure.getMessage().contains("private"));
    }
}
