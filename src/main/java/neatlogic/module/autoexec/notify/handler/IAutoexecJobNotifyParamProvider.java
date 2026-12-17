package neatlogic.module.autoexec.notify.handler;

import com.alibaba.fastjson.JSONObject;
import neatlogic.framework.autoexec.dto.job.AutoexecJobVo;
import neatlogic.framework.notify.core.INotifyParam;

import java.util.List;

/** 组合工具作业通知扩展，统一提供编辑器可选参数及其运行时数据。 */
public interface IAutoexecJobNotifyParamProvider {
    /** 返回当前扩展提供的模板参数。 */
    List<? extends INotifyParam> getParams();

    /** 向本次通知的数据中追加扩展参数，保留已有字段。 */
    void appendData(AutoexecJobVo job, JSONObject data);
}
