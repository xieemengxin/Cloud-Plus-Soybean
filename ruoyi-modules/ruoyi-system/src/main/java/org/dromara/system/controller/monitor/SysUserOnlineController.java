package org.dromara.system.controller.monitor;

import cn.dev33.satoken.annotation.SaCheckPermission;
import cn.dev33.satoken.exception.NotLoginException;
import cn.dev33.satoken.stp.StpUtil;
import cn.hutool.core.bean.BeanUtil;
import cn.hutool.crypto.digest.DigestUtil;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.constant.CacheNames;
import org.dromara.common.core.domain.PageResult;
import org.dromara.common.core.domain.R;
import org.dromara.common.core.utils.StreamUtils;
import org.dromara.common.core.utils.StringUtils;
import org.dromara.common.core.utils.ThreadUtils;
import org.dromara.common.log.annotation.Log;
import org.dromara.common.log.enums.BusinessType;
import org.dromara.common.redis.annotation.RepeatSubmit;
import org.dromara.common.redis.utils.RedisUtils;
import org.dromara.common.web.core.BaseController;
import org.dromara.system.api.domain.SysUserOnline;
import org.springframework.web.bind.annotation.*;

import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.function.Supplier;

/**
 * 在线用户监控
 *
 * @author Lion Li
 */
@RequiredArgsConstructor
@RestController
@RequestMapping("/online")
public class SysUserOnlineController extends BaseController {

    /**
     * 获取在线用户监控列表
     *
     * @param ipaddr   IP地址
     * @param userName 用户名
     */
    @SaCheckPermission("monitor:online:list")
    @GetMapping("/list")
    public R<PageResult<SysUserOnline>> list(String ipaddr, String userName) {
        // 获取所有未过期的 token
        Collection<String> keys = RedisUtils.keys(CacheNames.ONLINE_TOKEN_KEY + "*");
        List<Supplier<SysUserOnline>> suppliers = keys.stream().map(key -> (Supplier<SysUserOnline>) () -> {
            String token = StringUtils.substringAfterLast(key, StringUtils.COLON);
            // 如果已经过期则跳过
            if (StpUtil.stpLogic.getTokenActiveTimeoutByToken(token) < -1) {
                return null;
            }
            return RedisUtils.getCacheObject(CacheNames.ONLINE_TOKEN_KEY + token);
        }).toList();
        List<SysUserOnline> userOnlineDTOList = ThreadUtils.virtualSubmitAll(suppliers);
        userOnlineDTOList.removeAll(Collections.singleton(null));
        if (StringUtils.isNotEmpty(ipaddr) && StringUtils.isNotEmpty(userName)) {
            userOnlineDTOList = StreamUtils.filter(userOnlineDTOList, userOnline ->
                StringUtils.equals(ipaddr, userOnline.getIpaddr()) &&
                    StringUtils.equals(userName, userOnline.getUserName())
            );
        } else if (StringUtils.isNotEmpty(ipaddr)) {
            userOnlineDTOList = StreamUtils.filter(userOnlineDTOList, userOnline ->
                StringUtils.equals(ipaddr, userOnline.getIpaddr())
            );
        } else if (StringUtils.isNotEmpty(userName)) {
            userOnlineDTOList = StreamUtils.filter(userOnlineDTOList, userOnline ->
                StringUtils.equals(userName, userOnline.getUserName())
            );
        }
        Collections.reverse(userOnlineDTOList);
        return R.ok(PageResult.build(toView(userOnlineDTOList)));
    }

    /**
     * 强退用户
     * <p>
     * 列表里给出的 tokenId 是令牌的摘要而不是令牌本身（令牌原值等于登录凭证，拿到就能冒充对方），
     * 这里在当前在线会话中找到摘要对应的令牌再踢出。
     *
     * @param tokenId 会话标识（令牌摘要）
     */
    @SaCheckPermission("monitor:online:forceLogout")
    @Log(title = "在线用户", businessType = BusinessType.FORCE)
    @RepeatSubmit()
    @DeleteMapping("/{tokenId}")
    public R<Void> forceLogout(@PathVariable String tokenId) {
        Collection<String> keys = RedisUtils.keys(CacheNames.ONLINE_TOKEN_KEY + "*");
        keys.stream()
            .map(key -> StringUtils.substringAfterLast(key, StringUtils.COLON))
            .filter(token -> StringUtils.equals(digest(token), tokenId))
            .findFirst()
            .ifPresent(SysUserOnlineController::kickout);
        return R.ok();
    }

    /**
     * 获取当前用户登录在线设备
     */
    @GetMapping()
    public R<PageResult<SysUserOnline>> getInfo() {
        // 获取指定账号 id 的 token 集合
        List<String> tokenIds = StpUtil.getTokenValueListByLoginId(StpUtil.getLoginIdAsString());
        List<Supplier<SysUserOnline>> suppliers = tokenIds.stream().map(token -> (Supplier<SysUserOnline>) () -> {
            if (StpUtil.stpLogic.getTokenActiveTimeoutByToken(token) < -1) {
                return null;
            }
            return RedisUtils.getCacheObject(CacheNames.ONLINE_TOKEN_KEY + token);
        }).toList();
        List<SysUserOnline> userOnlineDTOList = ThreadUtils.virtualSubmitAll(suppliers);
        //复制和处理 SysUserOnline 对象列表
        Collections.reverse(userOnlineDTOList);
        userOnlineDTOList.removeAll(Collections.singleton(null));
        return R.ok(PageResult.build(toView(userOnlineDTOList)));
    }

    /**
     * 强退当前在线设备
     *
     * @param tokenId 会话标识（令牌摘要）
     */
    @Log(title = "在线设备", businessType = BusinessType.FORCE)
    @RepeatSubmit()
    @DeleteMapping("/myself/{tokenId}")
    public R<Void> remove(@PathVariable("tokenId") String tokenId) {
        // 只在当前账号自己的令牌里找
        List<String> tokens = StpUtil.getTokenValueListByLoginId(StpUtil.getLoginIdAsString());
        tokens.stream()
            .filter(token -> StringUtils.equals(digest(token), tokenId))
            .findFirst()
            .ifPresent(SysUserOnlineController::kickout);
        return R.ok();
    }

    /**
     * 转成对外的在线用户视图：tokenId 换成令牌摘要，令牌原值不出服务端。
     *
     * @param list 在线会话
     * @return 在线用户视图
     */
    private static List<SysUserOnline> toView(List<SysUserOnline> list) {
        List<SysUserOnline> view = BeanUtil.copyToList(list, SysUserOnline.class);
        view.forEach(online -> online.setTokenId(digest(online.getTokenId())));
        return view;
    }

    /**
     * 令牌摘要，用作对外的会话标识。
     *
     * @param token 令牌原值
     * @return SHA-256 十六进制摘要；令牌为空时返回空串
     */
    private static String digest(String token) {
        return StringUtils.isBlank(token) ? "" : DigestUtil.sha256Hex(token);
    }

    /**
     * 踢出令牌对应的会话，令牌已失效时忽略。
     *
     * @param token 令牌原值
     */
    private static void kickout(String token) {
        try {
            StpUtil.kickoutByTokenValue(token);
        } catch (NotLoginException ignored) {
        }
    }

}
