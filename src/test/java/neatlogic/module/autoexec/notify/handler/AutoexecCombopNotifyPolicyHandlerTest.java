package neatlogic.module.autoexec.notify.handler;

import neatlogic.framework.dto.ConditionParamVo;
import org.junit.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;

/** 验证未安装扩展时组合工具通知仍走内置参数处理流程。 */
public class AutoexecCombopNotifyPolicyHandlerTest {
    /** 仅注册社区版处理器，不依赖额外的数据源或扩展实现。 */
    @Test
    public void exposesOnlyBuiltInJobParametersWithoutProviders() {
        try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext(AutoexecCombopNotifyPolicyHandler.class)) {
            AutoexecCombopNotifyPolicyHandler handler = context.getBean(AutoexecCombopNotifyPolicyHandler.class);
            assertFalse(handler.needConvertData());
            assertEquals(List.of("jobId", "jobName", "jobStatus", "jobPhaseList"),
                    handler.mySystemParamList().stream().map(ConditionParamVo::getName).toList());
        }
    }
}
