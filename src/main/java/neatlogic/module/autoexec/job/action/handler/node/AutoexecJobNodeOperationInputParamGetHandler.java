/*
 *
 * Copyright (C) 2025  TechSure Co., Ltd.  All Rights Reserved.
 * This file is part of the NeatLogic software.
 * Licensed under the NeatLogic Sustainable Use License (NSUL), Version 4.x – 2025.
 * You may use this file only in compliance with the License.
 * See the LICENSE file distributed with this work for the full license text.
 * Unless required by applicable law or agreed to in writing, software distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 *
 */

package neatlogic.module.autoexec.job.action.handler.node;

import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import neatlogic.framework.autoexec.constvalue.CombopOperationType;
import neatlogic.framework.autoexec.constvalue.JobAction;
import neatlogic.framework.autoexec.constvalue.ParamType;
import neatlogic.framework.autoexec.dto.AutoexecOperationVo;
import neatlogic.framework.autoexec.dto.AutoexecParamVo;
import neatlogic.framework.autoexec.dto.job.AutoexecJobPhaseNodeVo;
import neatlogic.framework.autoexec.dto.job.AutoexecJobPhaseOperationVo;
import neatlogic.framework.autoexec.dto.job.AutoexecJobVo;
import neatlogic.framework.autoexec.dto.script.AutoexecScriptVersionVo;
import neatlogic.framework.autoexec.job.action.core.AutoexecJobActionHandlerBase;
import neatlogic.framework.autoexec.util.AutoexecUtil;
import neatlogic.module.autoexec.service.AutoexecJobService;
import org.apache.commons.collections4.CollectionUtils;
import org.apache.commons.collections4.MapUtils;
import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.stereotype.Service;

import javax.annotation.Resource;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 查询阶段节点实际使用的输入参数，并按作业记录的脚本版本补充参数定义。
 *
 * @author lvzk
 * @since 2022/11/23 12:18
 **/
@Service
public class AutoexecJobNodeOperationInputParamGetHandler extends AutoexecJobActionHandlerBase {
    private final static Logger logger = LoggerFactory.getLogger(AutoexecJobNodeOperationInputParamGetHandler.class);
    @Resource
    AutoexecJobService autoexecJobService;
    @Resource
    private MongoTemplate mongoTemplate;

    @Override
    public String getName() {
        return JobAction.GET_NODE_OPERATION_INPUT_PARAM.getValue();
    }

    @Override
    public boolean myValidate(AutoexecJobVo jobVo) {
        currentPhaseIdValid(jobVo);
        currentResourceIdValid(jobVo);
        return true;
    }

    /** 从 Runner 获取阶段输入记录并组装控制台响应。 */
    @Override
    public JSONObject doMyService(AutoexecJobVo jobVo) {
        AutoexecJobPhaseNodeVo nodeVo = jobVo.getCurrentNode();
        JSONObject paramJson = jobVo.getActionParam();
        paramJson.put("phase", nodeVo.getJobPhaseName());
        List<AutoexecJobPhaseOperationVo> operationVoList = autoexecJobMapper.getJobPhaseOperationByJobIdAndPhaseId(jobVo.getId(), jobVo.getExecutePhase().getId());
        paramJson.put("execMode", jobVo.getExecutePhase().getExecMode());
        paramJson.put("ip", nodeVo.getHost());
        paramJson.put("port", nodeVo.getPort());
        String url = nodeVo.getRunnerUrl() + "/api/rest/job/phase/node/input/param/get";
        JSONObject paramsJson = JSONObject.parseObject(AutoexecUtil.requestRunner(url, paramJson));
        return new JSONObject().fluentPut("operationInputParamArray", buildOperationInputParams(operationVoList, paramsJson));
    }

    /** 批量加载参数定义，再使用每个作业操作的 Runner 记录填充实际值。 */
    JSONArray buildOperationInputParams(List<AutoexecJobPhaseOperationVo> operationVoList, JSONObject paramsJson) {
        Set<Long> scriptVersionIds = new LinkedHashSet<>();
        Set<Long> toolIds = new LinkedHashSet<>();
        for (AutoexecJobPhaseOperationVo operation : operationVoList) {
            if (Objects.equals(CombopOperationType.SCRIPT.getValue(), operation.getType())) {
                if (operation.getVersionId() != null) {
                    scriptVersionIds.add(operation.getVersionId());
                }
            } else {
                toolIds.add(operation.getOperationId());
            }
        }
        Map<Long, AutoexecScriptVersionVo> scriptParamVersions = Collections.emptyMap();
        Map<Long, AutoexecParamVo> scriptArguments = Collections.emptyMap();
        if (!scriptVersionIds.isEmpty()) {
            // 同一脚本在同一阶段可能使用多个版本，定义按版本 ID 匹配。
            List<Long> versionIds = new ArrayList<>(scriptVersionIds);
            scriptParamVersions = autoexecScriptMapper.getVersionIncludeParamByVersionIdList(versionIds).stream()
                    .collect(Collectors.toMap(AutoexecScriptVersionVo::getId, Function.identity()));
            scriptArguments = autoexecScriptMapper.getVersionIncludeArgumentByVersionIdList(versionIds).stream()
                    .filter(version -> version.getArgument() != null)
                    .collect(Collectors.toMap(AutoexecScriptVersionVo::getId, AutoexecScriptVersionVo::getArgument));
        }
        Map<Long, AutoexecOperationVo> tools = Collections.emptyMap();
        if (!toolIds.isEmpty()) {
            tools = autoexecToolMapper.getAutoexecOperationListByIdList(new ArrayList<>(toolIds)).stream()
                    .collect(Collectors.toMap(AutoexecOperationVo::getId, Function.identity()));
        }

        JSONArray operationInputParamList = new JSONArray();
        for (AutoexecJobPhaseOperationVo operationVo : operationVoList) {
            JSONObject paramOperation = paramsJson.getJSONObject(operationVo.getName() + "_" + operationVo.getId());
            JSONObject inputParams = null;
            JSONArray arguments = null;
            if (MapUtils.isNotEmpty(paramOperation)) {
                inputParams = paramOperation.getJSONObject("options");
                arguments = paramOperation.getJSONArray("arguments");
            }
            boolean script = Objects.equals(CombopOperationType.SCRIPT.getValue(), operationVo.getType());
            AutoexecScriptVersionVo version = script ? scriptParamVersions.get(operationVo.getVersionId()) : null;
            AutoexecOperationVo tool = script ? null : tools.get(operationVo.getOperationId());
            List<? extends AutoexecParamVo> inputParamList = Collections.emptyList();
            AutoexecParamVo argumentParam = null;
            if (script) {
                if (version != null) {
                    inputParamList = version.getInputParamList();
                }
                argumentParam = scriptArguments.get(operationVo.getVersionId());
            } else if (tool != null) {
                inputParamList = tool.getInputParamList();
                argumentParam = tool.getArgument();
            }

            JSONArray paramList = new JSONArray();
            JSONObject operationParam = new JSONObject();
            JSONObject argument = null;
            operationParam.put("name", operationVo.getName());
            operationParam.put("letter", operationVo.getLetter());
            operationParam.put("paramList", paramList);
            //arguments
            if (argumentParam != null || tool != null) {
                argument = new JSONObject();
                if (argumentParam != null) {
                    argument.put("name", argumentParam.getName());
                    argument.put("description", argumentParam.getDescription());
                }
                argument.put("key", "arguments");
                if (CollectionUtils.isNotEmpty(arguments)) {
                    argument.put("valueList", arguments.stream().map(o -> o instanceof JSONObject ? JSON.parseObject(o.toString()).getString("value") : o.toString()).collect(Collectors.toList()));
                }
                operationParam.put("argument", argument);
            }
            //input
            if (CollectionUtils.isNotEmpty(inputParamList)) {
                for (AutoexecParamVo paramVo : inputParamList) {
                    JSONObject param = new JSONObject();
                    param.put("name", paramVo.getName());
                    param.put("key", paramVo.getKey());
                    if (MapUtils.isNotEmpty(inputParams)) {
                        if (Objects.equals(paramVo.getType(), ParamType.FILE.getValue())) {
                            Object value = inputParams.get(paramVo.getKey());
                            if (value != null) {
                                String valueStr = value.toString().replace("file/", StringUtils.EMPTY);
                                try {
                                    param.put("value", JSON.parseArray(URLDecoder.decode(valueStr, StandardCharsets.UTF_8.toString())));
                                } catch (Exception ignored) {
                                    param.put("value", value);
                                }
                            }
                        } else {
                            param.put("value", inputParams.get(paramVo.getKey()));
                        }
                    }
                    param.put("description", paramVo.getDescription());
                    param.put("type", paramVo.getType());
                    paramList.add(param);
                }
            }

            if (CollectionUtils.isNotEmpty(paramList) || MapUtils.isNotEmpty(argument)) {
                operationInputParamList.add(operationParam);
            }
        }
        return operationInputParamList;
    }
}
