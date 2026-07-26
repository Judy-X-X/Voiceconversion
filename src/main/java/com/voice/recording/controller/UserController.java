package com.voice.recording.controller;

import com.voice.recording.context.UserContext;
import com.voice.recording.entity.User;
import com.voice.recording.service.UserService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import jakarta.servlet.http.HttpSession;
import java.util.HashMap;
import java.util.Map;

@RestController
@RequestMapping("/api/user")
@RequiredArgsConstructor
@CrossOrigin(originPatterns = "*", allowCredentials = "true")
public class UserController {

    private final UserService userService;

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
    public Map<String, Object> login(@RequestBody Map<String, String> params, HttpSession session) {
        String username = params.get("username");
        String password = params.get("password");
        
        User user = userService.login(username, password);
        Map<String, Object> result = new HashMap<>();
        
        if (user != null) {
            session.setAttribute("userId", user.getId());
            session.setAttribute("user", user);
            UserContext.setUser(user);
            
            result.put("success", true);
            result.put("user", user);
        } else {
            result.put("success", false);
            result.put("message", "用户名或密码错误");
        }
        return result;
    }

    @PostMapping("/register")
    public Map<String, Object> register(@RequestBody Map<String, String> params) {
        String username = params.get("username");
        String password = params.get("password");
        String nickname = params.get("nickname");
        
        Map<String, Object> result = new HashMap<>();
        try {
            User user = userService.register(username, password, nickname);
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
        Integer requestUserId = null;
        String requestUserIdValue = params.get("userId");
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
            User user = userService.updateUser(currentUserId, params);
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
}
