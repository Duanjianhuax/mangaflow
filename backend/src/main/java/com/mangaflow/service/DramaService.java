package com.mangaflow.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.mangaflow.common.BizException;
import com.mangaflow.common.PageResult;
import com.mangaflow.dto.Dtos;
import com.mangaflow.entity.CharacterAsset;
import com.mangaflow.entity.Drama;
import com.mangaflow.entity.GenTask;
import com.mangaflow.entity.ScriptVersion;
import com.mangaflow.mapper.CharacterAssetMapper;
import com.mangaflow.mapper.DramaMapper;
import com.mangaflow.mapper.GenTaskMapper;
import com.mangaflow.mapper.ScriptVersionMapper;
import com.mangaflow.security.LoginUser;
import com.mangaflow.security.UserContext;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Set;

@Service
@RequiredArgsConstructor
public class DramaService {

    private static final DateTimeFormatter DTF = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final Set<String> STATUS = Set.of("DRAFT", "WRITING", "PRODUCING", "LAUNCHED");

    private final DramaMapper dramaMapper;
    private final ScriptVersionMapper scriptVersionMapper;
    private final GenTaskMapper genTaskMapper;
    private final CharacterAssetMapper characterAssetMapper;

    public PageResult<Dtos.DramaVO> page(long pageNo, long size, String keyword, String status) {
        Long wsId = UserContext.workspaceId();
        Page<Drama> page = dramaMapper.selectPage(new Page<>(pageNo, size),
                Wrappers.<Drama>lambdaQuery()
                        .eq(Drama::getWorkspaceId, wsId)
                        .like(StringUtils.hasText(keyword), Drama::getTitle, keyword)
                        .eq(StringUtils.hasText(status), Drama::getStatus, status)
                        .orderByDesc(Drama::getUpdatedAt));
        return PageResult.of(page, this::toVO);
    }

    public Dtos.DramaVO detail(Long id) {
        return toVO(require(id));
    }

    @Transactional
    public Dtos.DramaVO create(Dtos.DramaCreateReq req) {
        LoginUser user = UserContext.require();
        Drama drama = new Drama();
        drama.setWorkspaceId(user.getWorkspaceId());
        drama.setTitle(req.title());
        drama.setGenre(req.genre() == null ? "都市" : req.genre());
        drama.setStyle(req.style() == null ? "国漫赛璐璐" : req.style());
        drama.setStatus("DRAFT");
        drama.setSynopsis(req.synopsis());
        drama.setEpisodeCount(0);
        drama.setCreatedBy(user.getId());
        drama.setCreatedAt(LocalDateTime.now());
        drama.setUpdatedAt(LocalDateTime.now());
        drama.setDeleted(0);
        dramaMapper.insert(drama);
        return toVO(drama);
    }

    public void updateStatus(Long id, String status) {
        if (!STATUS.contains(status)) {
            throw new BizException("非法的状态: " + status);
        }
        Drama drama = require(id);
        drama.setStatus(status);
        drama.setUpdatedAt(LocalDateTime.now());
        dramaMapper.updateById(drama);
    }

    public void delete(Long id) {
        require(id);
        dramaMapper.deleteById(id);
    }

    /** 统一的「取数 + 租户越权校验」入口：所有对剧目子资源的访问都必须先过这里 */
    public Drama require(Long id) {
        Drama drama = dramaMapper.selectById(id);
        if (drama == null) {
            throw BizException.notFound("漫剧");
        }
        if (!UserContext.workspaceId().equals(drama.getWorkspaceId())) {
            throw BizException.forbidden("无权访问其他工作空间的漫剧");
        }
        return drama;
    }

    public List<CharacterAsset> characters(Long dramaId) {
        require(dramaId);
        return characterAssetMapper.selectList(Wrappers.<CharacterAsset>lambdaQuery()
                .eq(CharacterAsset::getDramaId, dramaId)
                .orderByAsc(CharacterAsset::getId));
    }

    public CharacterAsset addCharacter(Long dramaId, Dtos.CharacterReq req) {
        Drama drama = require(dramaId);
        CharacterAsset c = new CharacterAsset();
        c.setDramaId(dramaId);
        c.setName(req.name());
        c.setDescription(req.description());
        c.setPrompt(req.prompt() == null
                ? "[" + drama.getStyle() + "] " + req.name() + "，" + req.description()
                : req.prompt());
        c.setSeed(req.seed() == null ? Math.abs(req.name().hashCode()) % 100000 : req.seed());
        c.setCreatedAt(LocalDateTime.now());
        characterAssetMapper.insert(c);
        return c;
    }

    public Dtos.DramaVO toVO(Drama d) {
        Long scriptCount = scriptVersionMapper.selectCount(Wrappers.<ScriptVersion>lambdaQuery()
                .eq(ScriptVersion::getDramaId, d.getId()));
        Long taskCount = genTaskMapper.selectCount(Wrappers.<GenTask>lambdaQuery()
                .eq(GenTask::getDramaId, d.getId()));
        return new Dtos.DramaVO(d.getId(), d.getTitle(), d.getGenre(), d.getStyle(), d.getStatus(),
                d.getSynopsis(), d.getCoverUrl(), d.getEpisodeCount(), scriptCount, taskCount,
                d.getCreatedAt() == null ? null : d.getCreatedAt().format(DTF),
                d.getUpdatedAt() == null ? null : d.getUpdatedAt().format(DTF));
    }
}
