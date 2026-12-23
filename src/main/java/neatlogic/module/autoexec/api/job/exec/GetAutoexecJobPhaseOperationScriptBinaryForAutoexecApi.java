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

package neatlogic.module.autoexec.api.job.exec;

import com.alibaba.fastjson.JSONObject;
import neatlogic.framework.auth.core.AuthAction;
import neatlogic.framework.autoexec.auth.AUTOEXEC_BASE;
import neatlogic.framework.autoexec.constvalue.JobSource;
import neatlogic.framework.autoexec.constvalue.ScriptParser;
import neatlogic.framework.autoexec.dao.mapper.AutoexecCatalogMapper;
import neatlogic.framework.autoexec.dao.mapper.AutoexecJobMapper;
import neatlogic.framework.autoexec.dao.mapper.AutoexecScriptMapper;
import neatlogic.framework.autoexec.dto.catalog.AutoexecCatalogVo;
import neatlogic.framework.autoexec.dto.job.AutoexecJobPhaseOperationVo;
import neatlogic.framework.autoexec.dto.job.AutoexecJobVo;
import neatlogic.framework.autoexec.dto.script.AutoexecScriptVersionVo;
import neatlogic.framework.autoexec.dto.script.AutoexecScriptVo;
import neatlogic.framework.autoexec.exception.*;
import neatlogic.framework.common.constvalue.ApiParamType;
import neatlogic.framework.common.util.FileUtil;
import neatlogic.framework.exception.type.ParamIrregularException;
import neatlogic.framework.file.dao.mapper.FileMapper;
import neatlogic.framework.file.dto.FileVo;
import neatlogic.framework.restful.annotation.*;
import neatlogic.framework.restful.constvalue.OperationTypeEnum;
import neatlogic.framework.restful.core.privateapi.binarystream.PrivateBinaryStreamApiComponentBase;
import neatlogic.module.autoexec.service.AutoexecCombopService;
import org.apache.commons.collections4.CollectionUtils;
import org.apache.commons.io.IOUtils;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Service;

import javax.annotation.Resource;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.InputStream;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;

/** 向 Runner 下发指定版本的执行脚本或脚本包。 */
@Service
@AuthAction(action = AUTOEXEC_BASE.class)
@OperationType(type = OperationTypeEnum.SEARCH)
public class GetAutoexecJobPhaseOperationScriptBinaryForAutoexecApi extends PrivateBinaryStreamApiComponentBase {

    @Resource
    private AutoexecScriptMapper autoexecScriptMapper;

    @Resource
    private AutoexecJobMapper autoexecJobMapper;

    @Resource
    private AutoexecCombopService autoexecCombopService;

    @Resource
    private AutoexecCatalogMapper autoexecCatalogMapper;

    @Resource
    private FileMapper fileMapper;

    @Override
    public String getToken() {
        return "autoexec/job/phase/operation/script/get/forautoexec";
    }

    @Override
    public String getName() {
        return "nmaa.getautoexecjobphaseoperationscriptbinaryforautoexecapi.getname";
    }

    @Override
    public String getConfig() {
        return null;
    }

    /** 解析作业或脚本引用，按请求返回文件流或 JSON 格式的脚本内容。 */
    @Input({
            @Param(name = "jobId", type = ApiParamType.LONG, desc = "term.autoexec.jobid"),
            @Param(name = "operationType", type = ApiParamType.STRING, desc = "term.autoexec.operationtype"),
            @Param(name = "operationId", type = ApiParamType.STRING, desc = "term.autoexec.operationid"),
            @Param(name = "scriptId", type = ApiParamType.LONG, desc = "nmaa.getautoexecjobphaseoperationscriptbinaryforautoexecapi.input.param.desc.scriptid"),
            @Param(name = "lastModified", type = ApiParamType.DOUBLE, desc = "nmaa.common.input.param.desc.lastmodified"),
            @Param(name = "acceptStream", type = ApiParamType.BOOLEAN, desc = "nmaa.getautoexecjobphaseoperationscriptbinaryforautoexecapi.input.param.desc.acceptstream")
    })
    @Output({
            @Param(name = "script", type = ApiParamType.STRING, desc = "nmaa.getautoexecjobphaseoperationscriptbinaryforautoexecapi.output.param.desc.script")
    })
    @Description(desc = "nmaa.getautoexecjobphaseoperationscriptbinaryforautoexecapi.getname")
    @Override
    public Object myDoService(JSONObject jsonObj, HttpServletRequest request, HttpServletResponse response) throws Exception {
        JSONObject result = new JSONObject();
        String operationType = jsonObj.getString("operationType");
        String operationId = jsonObj.getString("operationId");
        Long scriptId = jsonObj.getLong("scriptId");
        Long jobId = jsonObj.getLong("jobId");
        boolean acceptStream = jsonObj.getBoolean("acceptStream") == null || jsonObj.getBoolean("acceptStream");

        AutoexecScriptVo scriptVo = null;
        AutoexecScriptVersionVo scriptVersionVo = null;
        if (StringUtils.isNotBlank(operationType)) {
            // execrtool 直连脚本没有作业操作上下文，operationId 在这里表示脚本 ID。
            if (!Objects.equals(operationType, "script") || StringUtils.isBlank(operationId) || Objects.equals(operationId, "None")) {
                throw new ParamIrregularException("operationType | operationId");
            }
            Long scriptOperationId;
            try {
                scriptOperationId = Long.valueOf(operationId);
            } catch (NumberFormatException ex) {
                throw new ParamIrregularException("operationId");
            }
            scriptVo = autoexecScriptMapper.getScriptBaseInfoById(scriptOperationId);
            if (scriptVo == null) {
                throw new AutoexecScriptNotFoundException(scriptOperationId);
            }
            scriptVersionVo = autoexecScriptMapper.getActiveVersionWithUseLibsByScriptId(scriptOperationId);
            if (scriptVersionVo == null) {
                throw new AutoexecScriptHasNoActiveVersionException(scriptVo.getName());
            }
        } else if (StringUtils.isNotBlank(operationId) && !Objects.equals(operationId, "None")) {
            AutoexecJobVo jobVo = autoexecJobMapper.getJobInfo(jobId);
            if (jobVo == null) {
                throw new AutoexecJobNotFoundException(jobId.toString());
            }
            Long opId = Long.valueOf(operationId.substring(operationId.lastIndexOf("_") + 1));
            AutoexecJobPhaseOperationVo jobPhaseOperationVo = autoexecJobMapper.getJobPhaseOperationByOperationId(opId);
            if (jobPhaseOperationVo == null) {
                throw new AutoexecJobPhaseOperationNotFoundException(opId.toString());
            }
            scriptVo = autoexecScriptMapper.getScriptByVersionId(jobPhaseOperationVo.getVersionId());
            if (scriptVo == null) {
                throw new AutoexecScriptNotFoundException(scriptId);
            }
            //如果不是测试作业 则获取最新版本的脚本
            if (!Objects.equals(JobSource.TEST.getValue(), jobVo.getSource()) && !Objects.equals(JobSource.SCRIPT_TEST.getValue(), jobVo.getSource())) {
                scriptVersionVo = autoexecScriptMapper.getActiveVersionWithUseLibsByScriptId(scriptVo.getId());
                if (scriptVersionVo == null) {
                    throw new AutoexecScriptVersionHasNoActivedException(scriptVo.getName());
                }
                //update job 对应operation version_id
                if (!Objects.equals(jobPhaseOperationVo.getVersionId(), scriptVersionVo.getId())) {
                    autoexecJobMapper.updateJobPhaseOperationVersionIdByJobIdAndOperationId(scriptVersionVo.getId(), jobId, scriptVersionVo.getScriptId());
                }
            } else {
                scriptVersionVo = autoexecScriptMapper.getVersionWithUseLibByVersionId(jobPhaseOperationVo.getVersionId());
                if (scriptVersionVo == null) {
                    throw new AutoexecScriptVersionNotFoundException(jobPhaseOperationVo.getName() + ":" + jobPhaseOperationVo.getVersionId());
                }
            }
        } else if (scriptId != null) {
            scriptVo = autoexecScriptMapper.getScriptBaseInfoById(scriptId);
            if (scriptVo == null) {
                throw new AutoexecScriptNotFoundException(scriptId);
            }
            scriptVersionVo = autoexecScriptMapper.getActiveVersionWithUseLibsByScriptId(scriptId);
            if (scriptVersionVo == null) {
                throw new AutoexecScriptHasNoActiveVersionException(scriptVo.getName());
            }
        } else {
            throw new ParamIrregularException("operationId | scriptId");
        }

        BigDecimal lastModified = null;
        if (jsonObj.getDouble("lastModified") != null) {
            lastModified = new BigDecimal(Double.toString(jsonObj.getDouble("lastModified")));
        }
        //获取脚本目录
        String scriptCatalog = "";
        AutoexecCatalogVo scriptCatalogVo = autoexecCatalogMapper.getAutoexecCatalogByScriptId(scriptVo.getId());
        if (scriptCatalogVo != null) {
            List<AutoexecCatalogVo> catalogVoList = autoexecCatalogMapper.getParentListAndSelfByLR(scriptCatalogVo.getLft(), scriptCatalogVo.getRht());
            if (CollectionUtils.isNotEmpty(catalogVoList)) {
                scriptCatalog = catalogVoList.stream().map(AutoexecCatalogVo::getName).collect(Collectors.joining(File.separator));
            }
        }
        //查询是否被依赖
        List<Long> libScriptIdList = autoexecScriptMapper.getScriptVersionIdListByLibScriptId(scriptVo.getId());
        if (response != null) {
            response.setHeader("ScriptCatalog", scriptCatalog);
            response.setHeader("ScriptId", scriptVo.getId().toString());
            response.setHeader("ScriptName", neatlogic.framework.util.FileUtil.getEncodedFileName(scriptVo.getName()));
            response.setHeader("ScriptVersionId", scriptVersionVo.getId().toString());
            response.setHeader("ScriptInterpreter", scriptVersionVo.getParser());
            response.setHeader("ScriptIsLib", CollectionUtils.isEmpty(libScriptIdList) ? "0" : "1");
            response.setHeader("ScriptUseLibs", scriptVersionVo.getUseLib().toString());
            if (lastModified != null && lastModified.multiply(new BigDecimal("1000")).longValue() >= scriptVersionVo.getLcd().getTime()) {
                response.setStatus(205);
                response.getWriter().print(StringUtils.EMPTY);
            } else {
                //获取脚本内容
                if (acceptStream || scriptVersionVo.getPackageFileId() != null) {
                    InputStream in;
                    if (scriptVersionVo.getPackageFileId() != null) {
                        FileVo fileVo = fileMapper.getFileById(scriptVersionVo.getPackageFileId());
                        if (fileVo == null) {
                            throw new FileNotFoundException(scriptVersionVo.getPackageFileId().toString());
                        }
                        in = FileUtil.getData(fileVo.getPath());
                    } else {
                        String script = getExecutionScriptContent(scriptVersionVo);
                        in = IOUtils.toInputStream(script, StandardCharsets.UTF_8);
                    }
                    response.setContentType("application/octet-stream");
                    response.setHeader("Content-Disposition", " attachment; filename=\"" + neatlogic.framework.util.FileUtil.getEncodedFileName(scriptVo.getName()) + "\"");

                    OutputStream os = response.getOutputStream();
                    IOUtils.copyLarge(in, os);
                    os.flush();
                    os.close();
                    in.close();
                } else {
                    String script = getExecutionScriptContent(scriptVersionVo);
                    result.put("script", script);
                    result.put("scriptCatalog", scriptCatalog);
                    result.put("scriptId", scriptVersionVo.getScriptId());
                    result.put("scriptName", scriptVo.getName());
                    result.put("scriptVersionId", scriptVersionVo.getId());
                    result.put("scriptInterpreter", scriptVersionVo.getParser());
                    result.put("scriptIsLib", CollectionUtils.isEmpty(libScriptIdList) ? "0" : "1");
                    result.put("scriptUseLibs", scriptVersionVo.getUseLib());
                }
            }
        }
        return result;
    }

    /** 仅在下发 Shell 文本时将 CRLF 转为 LF，避免解释器把行尾回车当成语法的一部分。 */
    private String getExecutionScriptContent(AutoexecScriptVersionVo version) {
        String script = autoexecCombopService.getScriptVersionContent(version);
        ScriptParser parser = ScriptParser.getScriptParser(version.getParser());
        if (parser == ScriptParser.BASH || parser == ScriptParser.SH
                || parser == ScriptParser.KSH || parser == ScriptParser.CSH) {
            return script.replace("\r\n", "\n");
        }
        return script;
    }
}
