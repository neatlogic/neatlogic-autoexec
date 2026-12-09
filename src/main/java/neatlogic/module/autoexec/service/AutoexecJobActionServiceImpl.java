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

package neatlogic.module.autoexec.service;

import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import neatlogic.framework.asynchronization.threadlocal.TenantContext;
import neatlogic.framework.asynchronization.threadlocal.UserContext;
import neatlogic.framework.autoexec.constvalue.*;
import neatlogic.framework.autoexec.crossover.IAutoexecJobActionCrossoverService;
import neatlogic.framework.autoexec.dao.mapper.AutoexecJobMapper;
import neatlogic.framework.autoexec.dto.AutoexecParamVo;
import neatlogic.framework.autoexec.dto.combop.*;
import neatlogic.framework.autoexec.dto.global.param.AutoexecGlobalParamVo;
import neatlogic.framework.autoexec.dto.job.*;
import neatlogic.framework.autoexec.dto.node.AutoexecNodeVo;
import neatlogic.framework.autoexec.dto.scenario.AutoexecScenarioVo;
import neatlogic.framework.autoexec.exception.*;
import neatlogic.framework.autoexec.exception.job.*;
import neatlogic.framework.autoexec.job.action.core.AutoexecJobActionHandlerFactory;
import neatlogic.framework.autoexec.job.action.core.IAutoexecJobActionHandler;
import neatlogic.framework.autoexec.job.source.type.AutoexecJobSourceTypeHandlerFactory;
import neatlogic.framework.autoexec.job.source.type.IAutoexecJobSourceTypeHandler;
import neatlogic.framework.autoexec.script.paramtype.IScriptParamType;
import neatlogic.framework.autoexec.script.paramtype.ScriptParamTypeFactory;
import neatlogic.framework.autoexec.source.AutoexecJobSourceFactory;
import neatlogic.framework.autoexec.source.IAutoexecJobSource;
import neatlogic.framework.cmdb.crossover.IResourceAccountCrossoverMapper;
import neatlogic.framework.cmdb.dto.resourcecenter.AccountVo;
import neatlogic.framework.common.constvalue.systemuser.SystemUser;
import neatlogic.framework.config.ConfigManager;
import neatlogic.framework.crossover.CrossoverServiceFactory;
import neatlogic.framework.dao.mapper.UserMapper;
import neatlogic.framework.dto.AuthenticationInfoVo;
import neatlogic.framework.dto.UserVo;
import neatlogic.framework.exception.type.ParamIrregularException;
import neatlogic.framework.exception.type.ParamTypeNotFoundException;
import neatlogic.framework.exception.user.UserNotFoundException;
import neatlogic.framework.filter.core.LoginAuthHandlerBase;
import neatlogic.framework.scheduler.core.IJob;
import neatlogic.framework.scheduler.core.SchedulerManager;
import neatlogic.framework.scheduler.dto.JobObject;
import neatlogic.framework.scheduler.enums.JobLoadTriggerType;
import neatlogic.framework.scheduler.exception.ScheduleHandlerNotFoundException;
import neatlogic.framework.service.AuthenticationInfoService;
import neatlogic.module.autoexec.dao.mapper.AutoexecGlobalParamMapper;
import neatlogic.module.autoexec.dao.mapper.AutoexecScenarioMapper;
import neatlogic.module.autoexec.schedule.plugin.AutoexecJobAutoFireJob;
import org.apache.commons.collections4.CollectionUtils;
import org.apache.commons.collections4.MapUtils;
import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import javax.annotation.Resource;
import java.util.*;
import java.util.stream.Collectors;

/**
 * @author lvzk
 * @since 2021/4/27 11:30
 **/
@Service
public class AutoexecJobActionServiceImpl implements AutoexecJobActionService, IAutoexecJobActionCrossoverService {
    private static final Logger logger = LoggerFactory.getLogger(AutoexecJobActionServiceImpl.class);

    @Resource
    AutoexecJobService autoexecJobService;

    @Resource
    AutoexecCombopService autoexecCombopService;

    @Resource
    AutoexecJobMapper autoexecJobMapper;

    @Resource
    UserMapper userMapper;

    @Resource
    AutoexecProfileServiceImpl autoexecProfileService;

    @Resource
    AutoexecGlobalParamMapper globalParamMapper;

    @Resource
    AutoexecScenarioMapper autoexecScenarioMapper;

    @Resource
    private AuthenticationInfoService authenticationInfoService;

    /**
     * 拼装给proxy的param
     *
     * @param paramJson 返回param值
     * @param jobVo     作业
     */
    @Override
    public void getFireParamJson(JSONObject paramJson, AutoexecJobVo jobVo) {
        paramJson.put("jobId", jobVo.getId());
        paramJson.put("tenant", TenantContext.get().getTenantUuid());
        paramJson.put("preJobId", null); //给后续ITSM对接使用
        paramJson.put("roundCount", jobVo.getRoundCount());
        paramJson.put("execUser", jobVo.getExecUser());
        paramJson.put("passThroughEnv", null); //回调需要的返回的参数
        List<AutoexecParamVo> runTimeParamList = jobVo.getRunTimeParamList();
        JSONObject argJson = new JSONObject();
        for (AutoexecParamVo runtimeParam : runTimeParamList) {
            argJson.put(runtimeParam.getKey(), getValueByParamType(runtimeParam));
        }
        //工具库测试|重跑节点
        if (CollectionUtils.isNotEmpty(jobVo.getExecuteJobNodeVoList())) {
            paramJson.put("noFireNext", 1);
            List<AutoexecJobPhaseNodeVo> nodeVoList = jobVo.getExecuteJobNodeVoList();
            Long protocolId = nodeVoList.get(0).getProtocolId();
            String userName = nodeVoList.get(0).getUserName();
            paramJson.put("runNode", new JSONArray() {{
                Map<Long, AccountVo> resourceAccountMap = new HashMap<>();
                IResourceAccountCrossoverMapper resourceAccountCrossoverMapper = CrossoverServiceFactory.getApi(IResourceAccountCrossoverMapper.class);
                List<AccountVo> accountVoList = resourceAccountCrossoverMapper.getResourceAccountListByResourceIdAndProtocolAndAccount(nodeVoList.stream().map(AutoexecJobPhaseNodeVo::getResourceId).collect(Collectors.toList()), protocolId, userName);
                accountVoList.forEach(o -> {
                    resourceAccountMap.put(o.getResourceId(), o);
                });
                for (AutoexecJobPhaseNodeVo nodeVo : nodeVoList) {
                    add(new JSONObject() {{
                        AccountVo accountVo = resourceAccountMap.get(nodeVo.getResourceId());
                        put("protocol", accountVo.getProtocol());
                        put("username", accountVo.getAccount());
                        put("password", accountVo.getPasswordPlain());
                        put("protocolPort", accountVo.getProtocolPort());
                        put("nodeId", nodeVo.getId());
                        put("nodeName", nodeVo.getNodeName());
                        put("nodeType", nodeVo.getNodeType());
                        put("resourceId", nodeVo.getResourceId());
                        put("host", nodeVo.getHost());
                        put("port", nodeVo.getPort());
                    }});
                }
            }});
        }
        paramJson.put("arg", new JSONObject());
        paramJson.put("opt", argJson);
        Map<Integer, List<AutoexecJobPhaseVo>> groupPhaseListMap = new LinkedHashMap<>();
        for (AutoexecJobPhaseVo jobPhase : jobVo.getPhaseList()) {
            groupPhaseListMap.computeIfAbsent(jobPhase.getJobGroupVo().getSort(), k -> new ArrayList<>()).add(jobPhase);
        }
        paramJson.put("runFlow", new JSONArray() {{
            for (Map.Entry<Integer, List<AutoexecJobPhaseVo>> jobPhaseMapEntry : groupPhaseListMap.entrySet()) {
                Integer groupSort = jobPhaseMapEntry.getKey();
                List<AutoexecJobPhaseVo> groupJobPhaseList = jobPhaseMapEntry.getValue();
                add(new JSONObject() {{
                    put("groupNo", groupSort);
                    AutoexecJobGroupVo jobGroupVo = autoexecJobMapper.getJobGroupByJobIdAndSort(jobVo.getId(), groupSort);
                    put("execStrategy", jobGroupVo.getPolicy());
                    put("roundCount", jobGroupVo.getRoundCount());
                    put("phases", new JSONArray() {{
                        for (AutoexecJobPhaseVo jobPhase : groupJobPhaseList) {
                            add(new JSONObject() {{
                                put("phaseName", jobPhase.getName());
                                put("phaseType", jobPhase.getExecMode());
                                put("execRound", jobPhase.getExecutePolicy());
                                put("roundCount", jobPhase.getRoundCount());
                                put("operations", getOperationFireParam(jobVo, jobPhase, jobPhase.getOperationList()));
                            }});
                        }
                    }});
                }});
            }
        }});
        //补充各个作业来源类型的特殊参数，如：发布的environment
        IAutoexecJobSource jobSource = AutoexecJobSourceFactory.getEnumInstance(jobVo.getSource());
        if (jobSource == null) {
            throw new AutoexecJobSourceInvalidException(jobVo.getSource());
        }
        IAutoexecJobSourceTypeHandler autoexecJobSourceActionHandler = AutoexecJobSourceTypeHandlerFactory.getAction(jobSource.getType());
        autoexecJobSourceActionHandler.getFireParamJson(paramJson, jobVo);
    }

    /**
     * 获取作业工具param
     *
     * @param jobOperationVoList 作业工具列表
     * @return 作业工具param
     */
    private JSONArray getOperationFireParam(AutoexecJobVo jobVo, AutoexecJobPhaseVo jobPhaseVo, List<AutoexecJobPhaseOperationVo> jobOperationVoList) {
        return new JSONArray() {{
            for (AutoexecJobPhaseOperationVo operationVo : jobOperationVoList) {
                JSONObject param = operationVo.getParam();
                JSONArray inputParamArray = param.getJSONArray("inputParamList");
                JSONArray argumentList = param.getJSONArray("argumentList");
                Map<String, Object> profileKeyValueMap = new HashMap<>();
                Map<String, Object> globalParamKeyValueMap = new HashMap<>();
                List<String> globalParamKeyList = new ArrayList<>();
                List<String> profileKeyList = new ArrayList<>();
                //批量查询 inputParam profile 和 全局参数的值
                if (CollectionUtils.isNotEmpty(inputParamArray)) {
                    for (int i = 0; i < inputParamArray.size(); i++) {
                        JSONObject inputParam = inputParamArray.getJSONObject(i);
                        if (Objects.equals(ParamMappingMode.PROFILE.getValue(), inputParam.getString("mappingMode"))) {
                            profileKeyList.add(inputParam.getString("key"));
                        }
                        if (Objects.equals(ParamMappingMode.GLOBAL_PARAM.getValue(), inputParam.getString("mappingMode"))) {
                            globalParamKeyList.add(inputParam.getString("value"));
                        }
                    }
                }
                //批量查询 自由参数的全局参数
                if (CollectionUtils.isNotEmpty(argumentList)) {
                    for (int i = 0; i < argumentList.size(); i++) {
                        JSONObject argumentJson = argumentList.getJSONObject(i);
                        if (Objects.equals(ParamMappingMode.GLOBAL_PARAM.getValue(), argumentJson.getString("mappingMode"))) {
                            globalParamKeyList.add(argumentJson.getString("value"));
                        } else if (Objects.equals(ParamMappingMode.PROFILE.getValue(), argumentJson.getString("mappingMode"))) {
                            profileKeyList.add("argument" + argumentJson.getString("key"));
                        }
                    }
                }

                if ((CollectionUtils.isNotEmpty(inputParamArray) || CollectionUtils.isNotEmpty(argumentList)) && operationVo.getProfileId() != null) {
                    profileKeyValueMap = autoexecProfileService.getAutoexecProfileParamListByKeyListAndProfileId(jobVo, profileKeyList, operationVo.getProfileId());
                }

                if (CollectionUtils.isNotEmpty(globalParamKeyList)) {
                    List<AutoexecGlobalParamVo> globalParamVos = globalParamMapper.getGlobalParamByKeyList(globalParamKeyList);
                    if (CollectionUtils.isNotEmpty(globalParamVos)) {
                        globalParamKeyValueMap = globalParamVos.stream().filter(o -> o.getDefaultValue() != null).collect(Collectors.toMap(AutoexecGlobalParamVo::getKey, AutoexecGlobalParamVo::getDefaultValue));
                    }

                }
                Map<String, Object> finalProfileKeyValueMap = profileKeyValueMap;
                Map<String, Object> finalGlobalParamKeyValueMap = globalParamKeyValueMap;
                add(new JSONObject() {{
                    put("opId", operationVo.getName() + "_" + operationVo.getId());
                    put("opName", operationVo.getName());
                    put("opType", operationVo.getExecMode());
                    put("opLetter", operationVo.getLetter());
                    put("failIgnore", operationVo.getFailIgnore());
                    put("isScript", Objects.equals(operationVo.getType(), ToolType.SCRIPT.getValue()) ? 1 : 0);
                    put("scriptId", operationVo.getScriptId() == null ? operationVo.getOperationId() : operationVo.getScriptId());
                    put("interpreter", operationVo.getParser());
                    put("help", operationVo.getDescription());
                    if (CollectionUtils.isNotEmpty(argumentList)) {
                        for (int i = 0; i < argumentList.size(); i++) {
                            JSONObject argumentJson = argumentList.getJSONObject(i);
                            argumentJson.remove("name");
                            argumentJson.remove("description");
                            if (Objects.equals(ParamMappingMode.RUNTIME_PARAM.getValue(), argumentJson.getString("mappingMode"))) {
                                argumentJson.put("value", String.format("${%s}", argumentJson.getString("value")));
                            }
                            if (Objects.equals(ParamMappingMode.GLOBAL_PARAM.getValue(), argumentJson.getString("mappingMode"))) {
                                argumentJson.put("value", finalGlobalParamKeyValueMap.get(argumentJson.getString("value")));
                            }
                            if (Objects.equals(ParamMappingMode.PROFILE.getValue(), argumentJson.getString("mappingMode"))) {
                                argumentJson.put("value", finalProfileKeyValueMap.get("argument" + argumentJson.getString("value")));
                            }
                            argumentJson.remove("mappingMode");
                        }
                    }
                    put("arg", argumentList);
                    put("opt", new JSONObject() {{
                        if (CollectionUtils.isNotEmpty(inputParamArray)) {
                            for (Object arg : inputParamArray) {
                                JSONObject argJson = JSON.parseObject(arg.toString());
                                String value = argJson.getString("value");
                                if (Objects.equals(ParamMappingMode.CONSTANT.getValue(), argJson.getString("mappingMode"))) {
                                    put(argJson.getString("key"), getValueByParamType(argJson, jobPhaseVo, operationVo));
                                } else if (Objects.equals(ParamMappingMode.RUNTIME_PARAM.getValue(), argJson.getString("mappingMode"))) {
                                    put(argJson.getString("key"), String.format("${%s}", value));
                                } else if (Arrays.asList(ParamMappingMode.PRE_NODE_OUTPUT_PARAM.getValue(), ParamMappingMode.PRE_NODE_OUTPUT_PARAM_KEY.getValue()).contains(argJson.getString("mappingMode"))) {
                                    put(argJson.getString("key"), value);
                                } else if (Objects.equals(ParamMappingMode.PROFILE.getValue(), argJson.getString("mappingMode"))) {
                                    put(argJson.getString("key"), finalProfileKeyValueMap.get(argJson.getString("key")));
                                } else if (Objects.equals(ParamMappingMode.GLOBAL_PARAM.getValue(), argJson.getString("mappingMode"))) {
                                    put(argJson.getString("key"), finalGlobalParamKeyValueMap.get(argJson.getString("value")));
                                } else {
                                    put(argJson.getString("key"), StringUtils.EMPTY);
                                }
                            }
                        }
                    }});
                    put("desc", new JSONObject() {{
                        if (CollectionUtils.isNotEmpty(param.getJSONArray("inputParamList"))) {
                            for (Object arg : param.getJSONArray("inputParamList")) {
                                JSONObject argJson = JSON.parseObject(arg.toString());
                                put(argJson.getString("key"), argJson.getString("type"));
                            }
                        }
                    }});
                    put("output", new JSONObject() {{
                        if (CollectionUtils.isNotEmpty(param.getJSONArray("outputParamList"))) {
                            for (Object arg : param.getJSONArray("outputParamList")) {
                                JSONObject argJson = JSON.parseObject(arg.toString());
                                JSONObject outputParamJson = new JSONObject();
                                put(argJson.getString("key"), outputParamJson);
                                outputParamJson.put("opt", argJson.getString("key"));
                                outputParamJson.put("type", argJson.getString("type"));
                                outputParamJson.put("defaultValue", argJson.getString("defaultValue"));
                            }
                        }
                    }});
                    if (StringUtils.isNotBlank(param.getString("condition"))) {
                        put("condition", param.getString("condition"));
                        JSONArray ifArray = param.getJSONArray("ifList");
                        if (CollectionUtils.isNotEmpty(ifArray)) {
                            List<AutoexecJobPhaseOperationVo> ifJobOperationList = JSON.parseArray(ifArray.toJSONString(), AutoexecJobPhaseOperationVo.class);
                            put("if", getOperationFireParam(jobVo, jobPhaseVo, ifJobOperationList));
                        }
                        JSONArray elseArray = param.getJSONArray("elseList");
                        if (CollectionUtils.isNotEmpty(elseArray)) {
                            List<AutoexecJobPhaseOperationVo> elseJobOperationList = JSON.parseArray(elseArray.toJSONString(), AutoexecJobPhaseOperationVo.class);
                            put("else", getOperationFireParam(jobVo, jobPhaseVo, elseJobOperationList));
                        }
                    }
                    if (StringUtils.isNotBlank(param.getString("loopItems"))) {
                        put("loopItems", param.getString("loopItems"));
                        put("loopItemVar", param.getString("loopItemVar"));
                        JSONArray operations = param.getJSONArray("operations");
                        if (CollectionUtils.isNotEmpty(operations)) {
                            List<AutoexecJobPhaseOperationVo> loopJobOperationList = JSON.parseArray(operations.toJSONString(), AutoexecJobPhaseOperationVo.class);
                            put("operations", getOperationFireParam(jobVo, jobPhaseVo, loopJobOperationList));
                        }
                    }
                }});
            }
        }};
    }

    /**
     * 根据参数值类型获取对应参数的值
     *
     * @param param 参数json
     * @return 值
     */
    private Object getValueByParamType(JSONObject param, AutoexecJobPhaseVo jobPhaseVo, AutoexecJobPhaseOperationVo operationVo) {
        String type = param.getString("type");
        Object value = param.get("value");
        try {
            if (value != null) {
                IScriptParamType paramType = ScriptParamTypeFactory.getHandler(type);
                if (paramType != null) {
                    value = paramType.getAutoexecParamByValue(value);
                }
            }
        } catch (Exception ex) {
            logger.error(ex.getMessage(), ex);
            throw new AutoexecJobOperationParamValueInvalidException(jobPhaseVo.getName(), operationVo.getName(), param.getString("name"), param.getString("value"));
        }
        return value;
    }

    /**
     * 根据参数值类型获取对应参数的值
     *
     * @param runtimeParam 参数json
     * @return 值
     */
    private Object getValueByParamType(AutoexecParamVo runtimeParam) {
        String type = runtimeParam.getType();
        Object value = runtimeParam.getValue();
        try {
            if (value != null) {
                IScriptParamType paramType = ScriptParamTypeFactory.getHandler(type);
                if (paramType != null) {
                    value = paramType.getAutoexecParamByValue(value);
                }
            }
        } catch (Exception ex) {
            logger.error(ex.getMessage(), ex);
            throw new AutoexecJobParamValueInvalidException(runtimeParam.getKey(), runtimeParam.getValue());
        }
        return value;
    }

    /**
     * 校验作业入参是否合法
     *
     * @param combopVo         组合工具
     * @param autoexecJobParam 作业入参
     */
    private void validateJobParam(AutoexecCombopVo combopVo, AutoexecJobVo autoexecJobParam) {
        AutoexecCombopConfigVo combopConfig = combopVo.getConfig();
        AutoexecCombopExecuteConfigVo combopExecuteConfig = combopConfig.getExecuteConfig();
        AutoexecCombopExecuteConfigVo jobParamExecuteConfig = autoexecJobParam.getExecuteConfig();
        //执行器组必填（非引用作业参数）
        if (combopVo.getNeedRunnerGroup()) {
            //如果组合工具没有配置执行器组
            if (combopExecuteConfig == null || combopExecuteConfig.getRunnerGroup() == null || combopExecuteConfig.getRunnerGroup().getValue() == null) {
                if (autoexecJobParam.getRunnerGroup() == null || autoexecJobParam.getRunnerGroup().getValue() == null) {
                    throw new RunnerGroupParamNullException();
                } else {
                    //组合工具没有设置，需当作常量处理
                    if (!Objects.equals(autoexecJobParam.getRunnerGroup().getMappingMode(), ParamMappingMode.CONSTANT.getValue())) {
                        throw new ExecuteUserMappingModeParamInvalidException(JSON.toJSONString(autoexecJobParam.getRunnerGroup()), ParamMappingMode.CONSTANT.getValue());
                    }
                }
            } else {
                //如果作业参数设置了mappingMode
                if (autoexecJobParam.getRunnerGroup() != null && autoexecJobParam.getRunnerGroup().getMappingMode() != null && !Objects.equals(combopExecuteConfig.getRunnerGroup().getMappingMode(), autoexecJobParam.getRunnerGroup().getMappingMode())) {
                    throw new RunnerGroupMappingModeParamInvalidException(JSON.toJSONString(autoexecJobParam.getRunnerGroup()), combopExecuteConfig.getRunnerGroup().getMappingMode());
                }
            }
        }
        //协议 组合工具和作业参数都没有设置
        if (combopVo.getNeedProtocol() && (combopExecuteConfig == null || combopExecuteConfig.getProtocolId() == null) && (jobParamExecuteConfig == null || jobParamExecuteConfig.getProtocolId() == null)) {
            throw new ProtocolIdParamNullException();
        }
        //执行用户
        if (combopVo.getNeedExecuteUser()) {
            //如果组合工具没有配置
            if (combopExecuteConfig == null || combopExecuteConfig.getExecuteUser() == null || combopExecuteConfig.getExecuteUser().getValue() == null) {
                //如果作业参数都没有设置
                if (jobParamExecuteConfig == null || jobParamExecuteConfig.getExecuteUser() == null || jobParamExecuteConfig.getExecuteUser().getValue() == null) {
                    throw new ExecuteUserValueParamNullException();
                } else {
                    //组合工具没有设置，需当作常量处理
                    if (!Objects.equals(jobParamExecuteConfig.getExecuteUser().getMappingMode(), ParamMappingMode.CONSTANT.getValue())) {
                        throw new ExecuteUserMappingModeParamInvalidException(JSON.toJSONString(jobParamExecuteConfig.getExecuteUser()), ParamMappingMode.CONSTANT.getValue());
                    }
                }
            } else {
                //如果作业参数设置了mappingMode
                if (jobParamExecuteConfig != null && jobParamExecuteConfig.getExecuteUser() != null && !Objects.equals(combopExecuteConfig.getExecuteUser().getMappingMode(), jobParamExecuteConfig.getExecuteUser().getMappingMode())) {
                    throw new ExecuteUserMappingModeParamInvalidException(JSON.toJSONString(jobParamExecuteConfig.getExecuteUser()), combopExecuteConfig.getExecuteUser().getMappingMode());
                }
            }
        }
        //作业参数必填
        List<AutoexecParamVo> combopRuntimeParamList = combopConfig.getRuntimeParamList();
        if (CollectionUtils.isNotEmpty(combopRuntimeParamList)) {
            for (AutoexecParamVo combopRuntimeParam : combopRuntimeParamList) {
                String combopRuntimeParamKey = combopRuntimeParam.getKey();
                String combopRuntimeParamName = combopRuntimeParam.getName();
                ParamType paramType = ParamType.getParamType(combopRuntimeParam.getType());
                if (paramType == null) {
                    throw new ParamTypeNotFoundException(combopRuntimeParam.getType());
                }
                Object combopRuntimeParamDefaultValue = combopRuntimeParam.getDefaultValue();
                if (
                        combopRuntimeParam.getIsRequired() == 1 &&
                                (MapUtils.isEmpty(autoexecJobParam.getParam()) || autoexecJobParam.getParam().get(combopRuntimeParamKey) == null || paramType.isValueEmpty(autoexecJobParam.getParam().get(combopRuntimeParamKey), combopRuntimeParamKey, combopRuntimeParamName))
                                && paramType.isValueEmpty(combopRuntimeParamDefaultValue, combopRuntimeParamKey, combopRuntimeParamName)
                ) {
                    throw new JobParamNullException(String.format("%s(%s)", combopRuntimeParamName, combopRuntimeParamKey));

                }
            }
        }
    }

    @Override
    public void validateAndCreateJobFromCombop(AutoexecJobVo autoexecJobParam) {
        validateAndCreateJobFromCombop(autoexecJobParam, false);
    }

    /** 需要在事务提交后复核路由的作业，将本次采用的执行器组与标签同步写入作业配置快照。 */
    protected void validateAndCreateJobFromCombop(AutoexecJobVo autoexecJobParam, boolean snapshotRunnerSettings) {
        IAutoexecJobSource jobSource = AutoexecJobSourceFactory.getEnumInstance(autoexecJobParam.getSource());
        if (jobSource == null) {
            throw new AutoexecJobSourceInvalidException(autoexecJobParam.getSource());
        }
        IAutoexecJobSourceTypeHandler autoexecJobSourceActionHandler = AutoexecJobSourceTypeHandlerFactory.getAction(jobSource.getType());
        AutoexecCombopVo combopVo = autoexecJobSourceActionHandler.getAutoexecCombop(autoexecJobParam);
        //作业执行权限校验
        autoexecJobSourceActionHandler.executeAuthCheck(autoexecJobParam);
        //设置作业执行节点
        AutoexecCombopConfigVo config = combopVo.getConfig();
        if (config == null) {
            throw new AutoexecCombopAtLeastOnePhaseException();
        }
        if (CollectionUtils.isEmpty(config.getCombopPhaseList())) {
            throw new AutoexecCombopAtLeastOnePhaseException();
        }
        if (CollectionUtils.isEmpty(config.getCombopGroupList())) {
            throw new AutoexecCombopAtLeastOneGroupException();
        }
        String isAutoexecJobParamValid = ConfigManager.getConfig(AutoexecTenantConfig.AUTOEXEC_JOB_PARAM_VALID);
        if (Objects.equals(isAutoexecJobParamValid, "1")) {
            validateJobParam(combopVo, autoexecJobParam);
        }
        AutoexecCombopExecuteConfigVo combopExecuteConfigVo = config.getExecuteConfig();
        if (autoexecJobParam.getExecuteConfig() != null) {
            //如果执行传进来的"执行用户"、"协议"为空则使用默认设定的值
            if (combopExecuteConfigVo == null) {
                combopExecuteConfigVo = new AutoexecCombopExecuteConfigVo();
            }
            if (autoexecJobParam.getExecuteConfig().getProtocolId() != null) {
                combopExecuteConfigVo.setProtocolId(autoexecJobParam.getExecuteConfig().getProtocolId());
            }
            if (autoexecJobParam.getExecuteConfig().getExecuteUser() != null) {
                combopExecuteConfigVo.setExecuteUser(autoexecJobParam.getExecuteConfig().getExecuteUser());
            }
            if (autoexecJobParam.getExecuteConfig().getExecuteNodeConfig() != null && !autoexecJobParam.getExecuteConfig().getExecuteNodeConfig().isNull()) {
                combopExecuteConfigVo.setExecuteNodeConfig(autoexecJobParam.getExecuteConfig().getExecuteNodeConfig());
            }

            config.setExecuteConfig(combopExecuteConfigVo);
            autoexecCombopService.verifyAutoexecCombopConfig(config, true);
        }

        if (combopExecuteConfigVo != null) {
            if (StringUtils.isBlank(autoexecJobParam.getParallelPolicy())) {
                if (combopExecuteConfigVo.getParallelPolicy() != null) {
                    autoexecJobParam.setParallelPolicy(combopExecuteConfigVo.getParallelPolicy());
                } else {
                    //组合工具的全局并发策略不存在则默认并发数，兼容老数据
                    if (autoexecJobParam.getRoundCount() != null || combopExecuteConfigVo.getRoundCount() != null) {
                        autoexecJobParam.setParallelPolicy(AutoexecParallelPolicy.ROUND_COUNT.getValue());
                    } else {
                        autoexecJobParam.setParallelPolicy(AutoexecParallelPolicy.PARALLEL.getValue());
                    }
                }
            }

            if (Objects.equals(autoexecJobParam.getParallelPolicy(), AutoexecParallelPolicy.ROUND_COUNT.getValue())) {
                //如果创建作业分批数入参不存在，则用组合工具的全局分批数
                if (autoexecJobParam.getRoundCount() == null) {
                    if (combopExecuteConfigVo.getRoundCount() != null) {
                        autoexecJobParam.setRoundCount(combopExecuteConfigVo.getRoundCount());
                    } else {
                        //组合工具的全局分批数不存在则默认分64批
                        autoexecJobParam.setRoundCount(64);
                    }
                }
                autoexecJobParam.setParallelCount(null);
            } else {
                autoexecJobParam.setRoundCount(null);
                if (autoexecJobParam.getParallelCount() == null) {
                    if (combopExecuteConfigVo.getParallelCount() != null) {
                        autoexecJobParam.setParallelCount(combopExecuteConfigVo.getParallelCount());
                    } else {
                        autoexecJobParam.setParallelCount(32);
                    }
                }
            }

            //如果作业入参数执行器组为null，则使用组合工具中的配置
            if (autoexecJobParam.getRunnerGroup() == null) {
                autoexecJobParam.setRunnerGroup(combopExecuteConfigVo.getRunnerGroup());
            }
            //如果作业入参数执行器组标签为null，则使用组合工具中的配置
            if (autoexecJobParam.getRunnerGroupTag() == null) {
                autoexecJobParam.setRunnerGroupTag(combopExecuteConfigVo.getRunnerGroupTag());
            }
            if (snapshotRunnerSettings) {
                combopExecuteConfigVo.setRunnerGroup(autoexecJobParam.getRunnerGroup());
                combopExecuteConfigVo.setRunnerGroupTag(autoexecJobParam.getRunnerGroupTag());
            }
            combopExecuteConfigVo.setParallelPolicy(autoexecJobParam.getParallelPolicy());
            combopExecuteConfigVo.setRoundCount(autoexecJobParam.getRoundCount());
            combopExecuteConfigVo.setParallelCount(autoexecJobParam.getParallelCount());
        }

        //根据场景名获取场景id
        if (StringUtils.isNotBlank(autoexecJobParam.getScenarioName())) {
            AutoexecScenarioVo scenarioVo = autoexecScenarioMapper.getScenarioByName(autoexecJobParam.getScenarioName());
            if (scenarioVo == null) {
                throw new AutoexecScenarioIsNotFoundException(autoexecJobParam.getScenarioName());
            }
            autoexecJobParam.setScenarioId(scenarioVo.getId());
        }
        autoexecJobParam.setConfigStr(JSON.toJSONString(config));
        autoexecJobParam.setRunTimeParamList(config.getRuntimeParamList());
        autoexecJobService.saveAutoexecCombopJob(autoexecJobParam);
        autoexecJobParam.setAction(JobAction.FIRE.getValue());
    }

    @Override
    public void validateCreateJob(AutoexecJobVo jobParam) throws Exception {
        UserVo user = SystemUser.SYSTEM.getUserVo();
        AuthenticationInfoVo authenticationInfo = SystemUser.SYSTEM.getAuthenticationInfoVo();
        if (!Objects.equals(jobParam.getExecUser(), SystemUser.SYSTEM.getUserUuid())) {
            user = userMapper.getActiveUserByUserUuid(jobParam.getExecUser());
            if (user == null) {
                throw new UserNotFoundException(jobParam.getExecUser());
            }
            authenticationInfo = authenticationInfoService.getAuthenticationInfo(user.getUuid());
            user.setAuthorization("GZIP_" + LoginAuthHandlerBase.buildJwt(user).getCc());
        }
        // 后台任务使用当前租户默认时区初始化。
        UserContext.init(user, authenticationInfo);
        validateAndCreateJobFromCombop(jobParam);
        jobParam.setAction(JobAction.FIRE.getValue());
        IAutoexecJobActionHandler fireAction = AutoexecJobActionHandlerFactory.getAction(JobAction.FIRE.getValue());
        fireAction.doService(jobParam);
    }

    @Transactional
    @Override
    public void getJobDetailAndFireJob(AutoexecJobVo jobVo) throws Exception {
        if (jobVo != null) {
            jobVo.setAction(JobAction.FIRE.getValue());
            jobVo.setExecuteJobGroupVo(autoexecJobMapper.getJobGroupByJobIdAndSort(jobVo.getId(), 0));
            autoexecJobService.getAutoexecJobDetail(jobVo);
            IAutoexecJobActionHandler fireAction = AutoexecJobActionHandlerFactory.getAction(JobAction.FIRE.getValue());
            fireAction.doService(jobVo);
        }
    }

    @Override
    public JSONObject createCombopJobAndFire(AutoexecJobVo jobVo) throws Exception {
        validateAndCreateJobFromCombop(jobVo);
        getJobDetailAndFireJob(jobVo);
        JSONObject result = new JSONObject();
        result.put("jobId", jobVo.getId());
        result.put("jobName", jobVo.getName());
        result.put("status", jobVo.getStatus());
        return result;
    }

    @Override
    public JSONObject getJobStatus(Long jobId) {
        JSONObject result = new JSONObject();
        AutoexecJobVo jobVo = autoexecJobMapper.getJobInfo(jobId);
        if (jobVo != null) {
            result.put("jobId", jobVo.getId());
            result.put("jobName", jobVo.getName());
            result.put("status", jobVo.getStatus());
            result.put("statusName", JobStatus.getText(jobVo.getStatus()));
        }
        return result;
    }

    /** 初始化作业执行用户，新上下文的默认时区由 framework 按租户解析。 */
    @Override
    public void initExecuteUserContext(AutoexecJobVo jobVo, JSONObject passThroughEnv) throws Exception {
        if (MapUtils.isEmpty(passThroughEnv)) {
            throw new ParamIrregularException("passThroughEnv");
        }
        if (!passThroughEnv.containsKey("EXECUSER_UUID")) {
            throw new AutoexecExecuteUserIsRequiredException();
        }
        String execUserUuid = passThroughEnv.getString("EXECUSER_UUID");
        UserVo execUser;
        AuthenticationInfoVo authenticationInfoVo;
        // TODO临时兼容systemUser
        if (Objects.equals(SystemUser.SYSTEM.getUserUuid(), execUserUuid)) {
            execUser = SystemUser.SYSTEM.getUserVo();
            authenticationInfoVo = SystemUser.SYSTEM.getAuthenticationInfoVo();
        } else if (Objects.equals(SystemUser.AUTOEXEC.getUserUuid(), execUserUuid)) {
            //autoexec脚本用的是autoexec虚拟用户
            execUser = SystemUser.AUTOEXEC.getUserVo();
            authenticationInfoVo = SystemUser.AUTOEXEC.getAuthenticationInfoVo();
        } else {
            execUser = userMapper.getUserBaseInfoByUuid(execUserUuid);
            if (execUser == null) {
                throw new UserNotFoundException(execUserUuid);
            }
            authenticationInfoVo = authenticationInfoService.getAuthenticationInfo(execUserUuid);
        }

        // 后台新上下文按当前租户默认时区初始化。
        UserContext.init(execUser, authenticationInfoVo);
        UserContext.get().setToken("GZIP_" + LoginAuthHandlerBase.buildJwt(execUser).getCc());
    }

    @Override
    public void settingJobFireMode(AutoexecJobVo jobVo) throws Exception {
        //如果是立即执行或者如果是自动开始且计划开始时间小于等于当前时间则直接激活作业
        if (jobVo.getTriggerType() == null || (Objects.equals(JobTriggerType.AUTO.getValue(), jobVo.getTriggerType()) && jobVo.getPlanStartTime().getTime() <= System.currentTimeMillis())) {
            IAutoexecJobActionHandler fireAction = AutoexecJobActionHandlerFactory.getAction(JobAction.FIRE.getValue());
            jobVo.setAction(JobAction.FIRE.getValue());
            fireAction.doService(jobVo);
        } else if (Objects.equals(JobTriggerType.AUTO.getValue(), jobVo.getTriggerType()) && jobVo.getPlanStartTime() != null) {
            IJob jobHandler = SchedulerManager.getHandler(AutoexecJobAutoFireJob.class.getName());
            if (jobHandler == null) {
                throw new ScheduleHandlerNotFoundException(AutoexecJobAutoFireJob.class.getName());
            }
            JobObject.Builder jobObjectBuilder = new JobObject.Builder(jobVo.getId().toString(), jobHandler.getGroupName(), jobHandler.getClassName(), TenantContext.get().getTenantUuid());
            jobHandler.reloadJob(jobObjectBuilder.build(), JobLoadTriggerType.INITIAL_CREATE);
        }
    }

    /** 创建与业务关联共享调用方事务；只接受带预期激活版本的手动作业。 */
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Long createReadyCombopJob(AutoexecJobVo job) {
        return createReadyCombopJob(job, null);
    }

    /** 仅在创建期间传递已确认的应用目标，作业快照不保存权限替代标记。 */
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Long createReadyCombopJob(AutoexecJobVo job, List<AutoexecNodeVo> applicationTargets) {
        AutoexecCombopVersionVo version = autoexecCombopService.getExecutableActiveVersion(job.getOperationId());
        if (!Objects.equals(version.getId(), job.getCombopVersionId()) || !Objects.equals(version.getId(), job.getInvokeId())) {
            throw new ParamIrregularException("version changed");
        }
        if (!JobTriggerType.MANUAL.getValue().equals(job.getTriggerType()) || !JobSource.COMBOP.getValue().equals(job.getSource())
                || !CombopOperationType.COMBOP.getValue().equals(job.getOperationType())) {
            throw new ParamIrregularException("manual combop job");
        }
        if (applicationTargets != null) {
            checkInheritedTargets(version.getConfig());
            List<AutoexecNodeVo> selected = requireExplicitTargets(job.getExecuteConfig()).getSelectNodeList();
            job.setApplicationAuthorizedTargetIds(requireMatchingApplicationTargets(selected, applicationTargets));
        }
        try {
            validateAndCreateJobFromCombop(job, true);
        } finally {
            job.setApplicationAuthorizedTargetIds(null);
        }
        return job.getId();
    }

    /** 对就绪作业串行复核版本、执行人、资源权限及连接路由后启动。 */
    @Override
    @Transactional
    public AutoexecJobVo startReadyTagentCombopJob(Long jobId) {
        return startReadyTagentCombopJob(jobId, null);
    }

    /** 在同一行锁下核对持久化目标与刚通过应用授权的目标。 */
    @Override
    @Transactional
    public AutoexecJobVo startReadyTagentCombopJob(Long jobId, List<AutoexecNodeVo> applicationTargets) {
        AutoexecJobVo job = autoexecJobMapper.getJobLockByJobId(jobId);
        if (job == null || !JobSource.COMBOP.getValue().equals(job.getSource())
                || !Objects.equals(job.getExecUser(), UserContext.get().getUserUuid())) {
            throw new ParamIrregularException("job executor");
        }
        AutoexecCombopVersionVo version = autoexecCombopService.getExecutableActiveVersion(job.getOperationId());
        if (!JobStatus.READY.getValue().equals(job.getStatus())) {
            return job;
        }
        AutoexecJobVo invoke = autoexecJobMapper.getJobInfoWithInvoke(jobId);
        if (invoke == null || !Objects.equals(invoke.getInvokeId(), version.getId())) {
            throw new ParamIrregularException("version changed");
        }
        AutoexecJobContentVo snapshot = autoexecJobMapper.getJobContent(job.getConfigHash());
        if (snapshot == null) {
            throw new AutoexecJobConfigNotFoundException(jobId);
        }
        AutoexecCombopVersionConfigVo config = JSON.parseObject(snapshot.getContent(), AutoexecCombopVersionConfigVo.class);
        // configHash 保存版本与执行配置；paramHash 保存创建时已求值的作业参数。
        if (StringUtils.isNotBlank(job.getParamHash())) {
            AutoexecJobContentVo params = autoexecJobMapper.getJobContent(job.getParamHash());
            if (params == null) {
                throw new AutoexecJobConfigNotFoundException(jobId);
            }
            config.setRuntimeParamList(JSON.parseArray(params.getContent(), AutoexecParamVo.class));
        }
        try {
            checkSnapshotTargets(job.getOperationId(), config, applicationTargets);
        } catch (ParamIrregularException ex) {
            throw new AutoexecJobTargetInvalidException(ex.getMessage());
        }
        job.setActionParam(new JSONObject());
        try {
            getJobDetailAndFireJob(job);
        } catch (RuntimeException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new IllegalStateException("启动就绪作业失败", ex);
        }
        return job;
    }

    /** 从已持久化的快照核对显式目标；动态过滤与上游目标不能作为已确认的主机列表。 */
    private void checkSnapshotTargets(Long operationId, AutoexecCombopVersionConfigVo config, List<AutoexecNodeVo> applicationTargets) {
        if (config == null || config.getExecuteConfig() == null) {
            throw new ParamIrregularException("execution config");
        }
        checkInheritedTargets(config);
        AutoexecCombopExecuteNodeConfigVo nodes = requireExplicitTargets(config.getExecuteConfig());
        List<AutoexecNodeVo> selected = nodes.getSelectNodeList();
        List<AutoexecNodeVo> inputs = nodes.getInputNodeList();
        if (applicationTargets != null) {
            requireMatchingApplicationTargets(selected, applicationTargets);
            autoexecJobService.checkApplicationTargets(operationId, config.getExecuteConfig().getPreCondition(), selected);
            autoexecJobService.validateTagentRoutes(config, selected);
        } else if (CollectionUtils.isNotEmpty(selected)) {
            autoexecJobService.checkSelectedTargets(operationId, config.getExecuteConfig().getPreCondition(), selected);
            autoexecJobService.validateTagentRoutes(config, selected);
        } else {
            autoexecJobService.validateTagentRoutes(config, inputs);
        }
    }

    /** 约束分组和阶段沿用全局节点及路由，无法在后台另选目标。 */
    private void checkInheritedTargets(AutoexecCombopVersionConfigVo config) {
        if (config == null) {
            throw new ParamIrregularException("execution config");
        }
        if (CollectionUtils.isNotEmpty(config.getCombopGroupList())) {
            for (AutoexecCombopGroupVo group : config.getCombopGroupList()) {
                if (group.getConfig() != null) {
                    checkInheritedTarget(group.getConfig().getExecuteConfig());
                }
            }
        }
        if (CollectionUtils.isNotEmpty(config.getCombopPhaseList())) {
            for (AutoexecCombopPhaseVo phase : config.getCombopPhaseList()) {
                if (phase.getConfig() != null && phase.getConfig().getExecuteConfig() != null
                        && Objects.equals(1, phase.getConfig().getExecuteConfig().getIsPresetExecuteConfig())) {
                    checkInheritedTarget(phase.getConfig().getExecuteConfig());
                }
            }
        }
    }

    /** 预先确认的快捷作业只能携带显式选定节点或输入地址。 */
    private AutoexecCombopExecuteNodeConfigVo requireExplicitTargets(AutoexecCombopExecuteConfigVo config) {
        if (config == null) {
            throw new ParamIrregularException("execution config");
        }
        AutoexecCombopExecuteNodeConfigVo nodes = config.getExecuteNodeConfig();
        if (nodes == null || MapUtils.isNotEmpty(nodes.getFilter()) || MapUtils.isNotEmpty(nodes.getOtherFilter())
                || CollectionUtils.isNotEmpty(nodes.getParamList()) || CollectionUtils.isNotEmpty(nodes.getPreOutputList())) {
            throw new ParamIrregularException("job target");
        }
        List<AutoexecNodeVo> selected = nodes.getSelectNodeList();
        List<AutoexecNodeVo> inputs = nodes.getInputNodeList();
        if (CollectionUtils.isEmpty(selected) == CollectionUtils.isEmpty(inputs)) {
            throw new ParamIrregularException("job target");
        }
        return nodes;
    }

    /** 应用授权清单必须与显式节点逐个匹配资源编号、地址和端口。 */
    private Set<Long> requireMatchingApplicationTargets(List<AutoexecNodeVo> selected, List<AutoexecNodeVo> applicationTargets) {
        if (CollectionUtils.isEmpty(selected) || selected.size() != applicationTargets.size()) {
            throw new ParamIrregularException("job target");
        }
        Map<Long, AutoexecNodeVo> allowed = new HashMap<>();
        for (AutoexecNodeVo node : applicationTargets) {
            if (node.getId() == null || allowed.put(node.getId(), node) != null) {
                throw new ParamIrregularException("job target");
            }
        }
        Set<Long> ids = new HashSet<>(allowed.keySet());
        for (AutoexecNodeVo node : selected) {
            AutoexecNodeVo authorized = allowed.remove(node.getId());
            if (authorized == null || !Objects.equals(node.getIp(), authorized.getIp())
                    || !Objects.equals(node.getPort(), authorized.getPort())) {
                throw new ParamIrregularException("job target");
            }
        }
        return ids;
    }

    /** 全局目标复核只适用于继承全局节点、路由和协议的阶段与分组。 */
    private void checkInheritedTarget(AutoexecCombopExecuteConfigVo local) {
        if (local != null && (local.getExecuteNodeConfig() != null && !local.getExecuteNodeConfig().isNull()
                || local.getProtocolId() != null || local.getRunnerGroup() != null || local.getRunnerGroupTag() != null
                || MapUtils.isNotEmpty(local.getPreCondition()))) {
            throw new ParamIrregularException("local execution target");
        }
    }
}
