/*Copyright (C) 2023  深圳极向量科技有限公司 All Rights Reserved.

This program is free software: you can redistribute it and/or modify
it under the terms of the GNU Affero General Public License as published by
the Free Software Foundation, either version 3 of the License, or
(at your option) any later version.

This program is distributed in the hope that it will be useful,
but WITHOUT ANY WARRANTY; without even the implied warranty of
MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
GNU Affero General Public License for more details.

You should have received a copy of the GNU Affero General Public License
along with this program.  If not, see <http://www.gnu.org/licenses/>.*/

package neatlogic.module.autoexec.dependency;

import neatlogic.framework.util.$;

import com.alibaba.fastjson.JSONObject;
import neatlogic.framework.asynchronization.threadlocal.TenantContext;
import neatlogic.framework.autoexec.constvalue.AutoexecFromType;
import neatlogic.framework.autoexec.constvalue.CombopOperationType;
import neatlogic.framework.autoexec.dao.mapper.AutoexecCombopMapper;
import neatlogic.framework.autoexec.dto.combop.*;
import neatlogic.framework.dependency.core.DefaultDependencyHandlerBase;
import neatlogic.framework.dependency.core.IFromType;
import neatlogic.framework.dependency.dto.DependencyInfoVo;
import neatlogic.framework.dependency.dto.DependencyVo;
import neatlogic.module.autoexec.dao.mapper.AutoexecCombopVersionMapper;
import org.apache.commons.collections4.CollectionUtils;
import org.apache.commons.collections4.MapUtils;
import org.springframework.stereotype.Component;

import javax.annotation.Resource;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

@Component
public class AutoexecScript2CombopPhaseOperationDependencyHandler extends DefaultDependencyHandlerBase {

    @Resource
    private AutoexecCombopMapper autoexecCombopMapper;

    @Resource
    private AutoexecCombopVersionMapper autoexecCombopVersionMapper;

    @Override
    protected DependencyInfoVo parse(DependencyVo dependencyVo) {
        JSONObject config = dependencyVo.getConfig();
        if (MapUtils.isEmpty(config)) {
            return null;
        }
        Long versionId = config.getLong("versionId");
        AutoexecCombopVersionVo autoexecCombopVersionVo = autoexecCombopVersionMapper.getAutoexecCombopVersionById(versionId);
        if (autoexecCombopVersionVo == null) {
            return null;
        }
        AutoexecCombopVersionConfigVo versionConfigVo = autoexecCombopVersionVo.getConfig();
        if (versionConfigVo == null) {
            return null;
        }
        List<AutoexecCombopPhaseVo> combopPhaseList = versionConfigVo.getCombopPhaseList();
        if (CollectionUtils.isEmpty(combopPhaseList)) {
            return null;
        }
        Long phaseId = config.getLong("phaseId");
        for (AutoexecCombopPhaseVo combopPhaseVo : combopPhaseList) {
            if (combopPhaseVo == null) {
                continue;
            }
            if (!Objects.equals(combopPhaseVo.getId(), phaseId)) {
                continue;
            }
            AutoexecCombopPhaseConfigVo phaseConfigVo = combopPhaseVo.getConfig();
            if (phaseConfigVo == null) {
                return null;
            }
            Long id = Long.valueOf(dependencyVo.getTo());
            AutoexecCombopPhaseOperationVo phaseOperationVo = findOperationById(phaseConfigVo.getPhaseOperationList(), id);
            if (phaseOperationVo == null || !CombopOperationType.SCRIPT.getValue().equals(phaseOperationVo.getOperationType())) {
                return null;
            }
            Long scriptId = phaseOperationVo.getOperationId();
            if (scriptId == null || !scriptId.toString().equals(dependencyVo.getFrom())) {
                return null;
            }
            AutoexecCombopVo autoexecCombopVo = autoexecCombopMapper.getAutoexecCombopById(autoexecCombopVersionVo.getCombopId());
            if (autoexecCombopVo == null) {
                return null;
            }
            String operationName = phaseOperationVo.getOperationName();
            String phaseName = combopPhaseVo.getName();
            String combopName = autoexecCombopVo.getName();
            JSONObject dependencyInfoConfig = new JSONObject();
            dependencyInfoConfig.put("combopId", autoexecCombopVo.getId());
            dependencyInfoConfig.put("versionId", autoexecCombopVersionVo.getId());
            List<String> pathList = new ArrayList<>();
            pathList.add($.t("nmar.dependency.combopprefix") + combopName + ")");
            pathList.add($.t("nmar.dependency.versionprefix") + autoexecCombopVersionVo.getVersion() + "(" + autoexecCombopVersionVo.getName() + ")");
            pathList.add($.t("nmar.dependency.phaseprefix") + phaseName + ")");
            String urlFormat = "/" + TenantContext.get().getTenantUuid() + "/autoexec.html#/action-detail?id=${DATA.combopId}&versionId=${DATA.versionId}";
            return new DependencyInfoVo(id, dependencyInfoConfig, operationName, pathList, urlFormat, this.getGroupName());
        }
        return null;
    }

    // 与保存依赖时的遍历范围一致，按节点 ID 区分同一脚本在阶段中的多次引用。
    private AutoexecCombopPhaseOperationVo findOperationById(List<AutoexecCombopPhaseOperationVo> operations, Long id) {
        if (CollectionUtils.isEmpty(operations)) {
            return null;
        }
        for (AutoexecCombopPhaseOperationVo operation : operations) {
            if (operation == null) {
                continue;
            }
            if (Objects.equals(operation.getId(), id)) {
                return operation;
            }
            AutoexecCombopPhaseOperationConfigVo config = operation.getConfig();
            if (config == null) {
                continue;
            }
            AutoexecCombopPhaseOperationVo match = findOperationById(config.getIfList(), id);
            if (match == null) {
                match = findOperationById(config.getElseList(), id);
            }
            if (match == null) {
                match = findOperationById(config.getOperations(), id);
            }
            if (match != null) {
                return match;
            }
        }
        return null;
    }

    @Override
    public IFromType getFromType() {
        return AutoexecFromType.SCRIPT;
    }
}
