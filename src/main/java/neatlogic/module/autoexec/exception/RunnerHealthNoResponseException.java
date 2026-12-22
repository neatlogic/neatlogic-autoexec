package neatlogic.module.autoexec.exception;

import neatlogic.framework.exception.core.ApiRuntimeException;

/** 健康检查未取得 HTTP 响应，供候选切换时优先保留其他节点的具体异常。 */
public class RunnerHealthNoResponseException extends ApiRuntimeException {
    public RunnerHealthNoResponseException(Long runnerMapId) {
        super("autoexec.runnerhealth.noresponse", String.valueOf(runnerMapId));
    }
}
