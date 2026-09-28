package com.voice.recording.controller;

import com.voice.recording.context.UserContext;
import com.voice.recording.entity.User;
import com.voice.recording.entity.VoiceNotification;
import com.voice.recording.service.VoiceNotificationService;
import com.voice.recording.service.UserService;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import jakarta.servlet.http.HttpSession;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/user")
@RequiredArgsConstructor
@CrossOrigin(originPatterns = "*", allowCredentials = "true")
public class UserController {

    private final UserService userService;
    private final VoiceNotificationService voiceNotificationService;

    private Integer resolveCurrentUserId(HttpSession session, Integer requestUserId, String headerUserId) {
        Object sessionUserId = session.getAttribute("userId");
        if (sessionUserId instanceof Integer) {
            return (Integer) sessionUserId;
        }
        if (requestUserId != null) {
            return requestUserId;
        }
        if (headerUserId != null && !headerUserId.isBlank()) {
            try {
                return Integer.valueOf(headerUserId.trim());
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
        return null;
    }

    @PostMapping("/login")
    public Map<String, Object> login(@RequestBody(required = false) Map<String, String> params, HttpSession session) {
        Map<String, Object> result = new HashMap<>();
        try {
            if (params == null || params.isEmpty()) {
                throw new RuntimeException("登录参数为空，请检查请求 Content-Type 是否为 application/json");
            }
            String username = params.get("username");
            String phone = params.get("phone");
            String password = params.get("password");

            String account = (phone != null && !phone.isBlank()) ? phone : username;
            if (password == null) {
                throw new RuntimeException("密码不能为空");
            }

            User user = userService.login(account, password);
            if (user == null) {
                throw new RuntimeException("登录失败");
            }
            session.setAttribute("userId", user.getId());
            session.setAttribute("user", user);
            UserContext.setUser(user);

            result.put("success", true);
            result.put("user", user);
        } catch (Exception e) {
            result.put("success", false);
            result.put("message", e.getMessage() == null || e.getMessage().isBlank() ? "登录失败" : e.getMessage());
        }
        return result;
    }

    @PostMapping("/register")
    public Map<String, Object> register(@RequestBody Map<String, String> params) {
        String username = params.get("username");
        String phone = params.get("phone");
        String password = params.get("password");
        String nickname = params.get("nickname");
        
        Map<String, Object> result = new HashMap<>();
        try {
            String accountPhone = phone != null && !phone.isBlank() ? phone : username;
            User user = userService.registerByPhone(accountPhone, password, nickname);
            result.put("success", true);
            result.put("user", user);
        } catch (Exception e) {
            result.put("success", false);
            result.put("message", e.getMessage());
        }
        return result;
    }

    @PostMapping("/logout")
    public Map<String, Object> logout(HttpSession session) {
        session.invalidate();
        UserContext.clear();
        
        Map<String, Object> result = new HashMap<>();
        result.put("success", true);
        return result;
    }

    @GetMapping("/current")
    public Map<String, Object> getCurrentUser(
            HttpSession session,
            @RequestParam(value = "userId", required = false) Integer userId,
            @RequestHeader(value = "X-User-Id", required = false) String headerUserId
    ) {
        Map<String, Object> result = new HashMap<>();
        Integer currentUserId = resolveCurrentUserId(session, userId, headerUserId);
        
        if (currentUserId != null) {
            User user = userService.getById(currentUserId);
            if (user != null) {
                session.setAttribute("userId", user.getId());
                session.setAttribute("user", user);
                result.put("success", true);
                result.put("user", user);
                return result;
            }
        }

        User sessionUser = (User) session.getAttribute("user");
        if (sessionUser != null) {
            session.setAttribute("userId", sessionUser.getId());
            result.put("success", true);
            result.put("user", sessionUser);
        } else {
            result.put("success", false);
            result.put("message", "未登录");
        }
        return result;
    }

    @PutMapping("/update")
    public Map<String, Object> updateUser(
            @RequestBody Map<String, String> params,
            HttpSession session,
            @RequestHeader(value = "X-User-Id", required = false) String headerUserId
    ) {
        Map<String, Object> result = new HashMap<>();
        Map<String, String> safeParams = params == null ? new HashMap<>() : new HashMap<>(params);
        safeParams.remove("role");
        Integer requestUserId = null;
        String requestUserIdValue = safeParams.get("userId");
        if (requestUserIdValue != null && !requestUserIdValue.isBlank()) {
            try {
                requestUserId = Integer.valueOf(requestUserIdValue.trim());
            } catch (NumberFormatException ignored) {
                requestUserId = null;
            }
        }
        
        Integer currentUserId = resolveCurrentUserId(session, requestUserId, headerUserId);
        if (currentUserId == null) {
            result.put("success", false);
            result.put("message", "未登录");
            return result;
        }
        
        try {
            User user = userService.updateUser(currentUserId, safeParams);
            session.setAttribute("userId", user.getId());
            session.setAttribute("user", user);
            UserContext.setUser(user);
            result.put("success", true);
            result.put("user", user);
        } catch (Exception e) {
            result.put("success", false);
            result.put("message", e.getMessage());
        }
        return result;
    }

    @GetMapping("/notifications")
    public Map<String, Object> listNotifications(
            HttpSession session,
            @RequestHeader(value = "X-User-Id", required = false) String headerUserId,
            @RequestParam(value = "page", required = false, defaultValue = "1") Integer page,
            @RequestParam(value = "pageSize", required = false, defaultValue = "20") Integer pageSize
    ) {
        Map<String, Object> result = new HashMap<>();
        try {
            Integer currentUserId = resolveCurrentUserId(session, null, headerUserId);
            if (currentUserId == null) {
                result.put("success", false);
                result.put("message", "未登录");
                result.put("data", new ArrayList<>());
                result.put("total", 0);
                return result;
            }
            LambdaQueryWrapper<VoiceNotification> wrapper = new LambdaQueryWrapper<VoiceNotification>()
                    .eq(VoiceNotification::getUserId, currentUserId)
                    .orderByDesc(VoiceNotification::getCreatedAt);
            Page<VoiceNotification> pageResult = voiceNotificationService.page(new Page<>(page, pageSize), wrapper);
            result.put("success", true);
            result.put("data", pageResult.getRecords());
            result.put("total", pageResult.getTotal());
            result.put("page", pageResult.getCurrent());
            result.put("pageSize", pageResult.getSize());
            return result;
        } catch (Exception e) {
            result.put("success", false);
            result.put("message", e.getMessage());
            result.put("data", new ArrayList<>());
            result.put("total", 0);
            return result;
        }
    }

    @PutMapping("/notifications/{id}/read")
    public Map<String, Object> markNotificationRead(
            @PathVariable Integer id,
            HttpSession session,
            @RequestHeader(value = "X-User-Id", required = false) String headerUserId
    ) {
        Map<String, Object> result = new HashMap<>();
        try {
            Integer currentUserId = resolveCurrentUserId(session, null, headerUserId);
            if (currentUserId == null) {
                throw new RuntimeException("未登录");
            }
            VoiceNotification notification = voiceNotificationService.getById(id);
            if (notification == null || !currentUserId.equals(notification.getUserId())) {
                throw new RuntimeException("消息不存在");
            }
            VoiceNotification update = new VoiceNotification();
            update.setId(id);
            update.setReadFlag(1);
            voiceNotificationService.updateById(update);
            result.put("success", true);
            result.put("message", "已读");
            return result;
        } catch (Exception e) {
            result.put("success", false);
            result.put("message", e.getMessage());
            return result;
        }
    }
}
