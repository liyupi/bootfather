package com.bootfather.core.system.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.bootfather.core.framework.api.StandardErrorCode;
import com.bootfather.core.framework.exception.BootFatherException;
import com.bootfather.core.system.domain.IamPositionEntity;
import com.bootfather.core.system.domain.IamUserPositionEntity;
import com.bootfather.core.system.mapper.IamPositionMapper;
import com.bootfather.core.system.mapper.IamUserPositionMapper;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Locale;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 企业组织岗位全生命周期管理服务。
 */
@Service
public class IamPositionService {

    private final IamPositionMapper positionMapper;
    private final IamUserPositionMapper userPositionMapper;

    public IamPositionService(IamPositionMapper positionMapper) {
        this(positionMapper, null);
    }

    @Autowired
    public IamPositionService(IamPositionMapper positionMapper, IamUserPositionMapper userPositionMapper) {
        this.positionMapper = positionMapper;
        this.userPositionMapper = userPositionMapper;
    }

    public List<PositionSummary> listPositions(String keyword, String status) {
        LambdaQueryWrapper<IamPositionEntity> wrapper = new LambdaQueryWrapper<>();
        if (keyword != null && !keyword.isBlank()) {
            String kw = keyword.trim();
            wrapper.and(w -> w.like(IamPositionEntity::getPositionCode, kw)
                    .or().like(IamPositionEntity::getPositionName, kw)
                    .or().like(IamPositionEntity::getGradeCode, kw));
        }
        if (status != null && !status.isBlank()) {
            wrapper.eq(IamPositionEntity::getStatus, status.trim().toUpperCase(Locale.ROOT));
        }
        wrapper.orderByAsc(IamPositionEntity::getSortOrder, IamPositionEntity::getId);
        return positionMapper.selectList(wrapper).stream().map(this::toSummary).toList();
    }

    @Transactional(rollbackFor = Exception.class)
    public PositionSummary createPosition(SavePositionCommand command) {
        String code = command.positionCode().trim().toUpperCase(Locale.ROOT);
        Long dup = positionMapper.selectCount(new LambdaQueryWrapper<IamPositionEntity>()
                .eq(IamPositionEntity::getPositionCode, code));
        if (dup != null && dup > 0) {
            throw new BootFatherException(StandardErrorCode.RESOURCE_CONFLICT, "岗位编码已存在: " + code);
        }
        IamPositionEntity entity = new IamPositionEntity();
        entity.setPositionCode(code);
        entity.setPositionName(command.positionName().trim());
        entity.setGradeCode(command.gradeCode() == null ? "" : command.gradeCode().trim());
        entity.setSortOrder(command.sortOrder() == null ? 0 : command.sortOrder());
        entity.setStatus(normalizeStatus(command.status()));
        entity.setRemark(command.remark() == null ? "" : command.remark().trim());
        positionMapper.insert(entity);
        return toSummary(entity);
    }

    @Transactional(rollbackFor = Exception.class)
    public PositionSummary updatePosition(Long id, SavePositionCommand command) {
        IamPositionEntity entity = positionMapper.selectById(id);
        if (entity == null) {
            throw new BootFatherException(StandardErrorCode.RESOURCE_NOT_FOUND, "岗位不存在: " + id);
        }
        entity.setPositionName(command.positionName().trim());
        if (command.gradeCode() != null) {
            entity.setGradeCode(command.gradeCode().trim());
        }
        if (command.sortOrder() != null) {
            entity.setSortOrder(command.sortOrder());
        }
        if (command.status() != null && !command.status().isBlank()) {
            entity.setStatus(normalizeStatus(command.status()));
        }
        if (command.remark() != null) {
            entity.setRemark(command.remark().trim());
        }
        positionMapper.updateById(entity);
        return toSummary(entity);
    }

    @Transactional(rollbackFor = Exception.class)
    public void deletePosition(Long id) {
        IamPositionEntity entity = positionMapper.selectById(id);
        if (entity == null) {
            throw new BootFatherException(StandardErrorCode.RESOURCE_NOT_FOUND, "岗位不存在: " + id);
        }
        if (userPositionMapper != null) {
            Long boundUsers = userPositionMapper.selectCount(new LambdaQueryWrapper<IamUserPositionEntity>()
                    .eq(IamUserPositionEntity::getPositionId, id));
            if (boundUsers != null && boundUsers > 0) {
                throw new BootFatherException(StandardErrorCode.RESOURCE_CONFLICT,
                        "该岗位仍关联了 " + boundUsers + " 名用户，请先解除用户岗位绑定后再删除");
            }
        }
        positionMapper.deleteById(id);
    }

    private PositionSummary toSummary(IamPositionEntity e) {
        return new PositionSummary(
                e.getId(),
                e.getPositionCode(),
                e.getPositionName(),
                e.getGradeCode(),
                e.getSortOrder(),
                e.getStatus(),
                e.getRemark(),
                e.getCreatedAt()
        );
    }

    private String normalizeStatus(String status) {
        if (status == null || status.isBlank()) {
            return "ACTIVE";
        }
        String normalized = status.trim().toUpperCase(Locale.ROOT);
        if (!"ACTIVE".equals(normalized) && !"DISABLED".equals(normalized)) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST,
                    "非法岗位状态: " + status + "（仅支持 ACTIVE / DISABLED）");
        }
        return normalized;
    }

    public record PositionSummary(
            Long id,
            String positionCode,
            String positionName,
            String gradeCode,
            Integer sortOrder,
            String status,
            String remark,
            LocalDateTime createdAt
    ) {
    }

    public record SavePositionCommand(
            String positionCode,
            String positionName,
            String gradeCode,
            Integer sortOrder,
            String status,
            String remark
    ) {
    }
}
