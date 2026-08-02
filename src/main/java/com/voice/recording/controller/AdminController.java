package com.voice.recording.controller;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.voice.recording.entity.User;
import com.voice.recording.entity.VoiceNotification;
import com.voice.recording.entity.VoiceTag;
import com.voice.recording.entity.VoiceRecording;
import com.voice.recording.service.UserService;
import com.voice.recording.service.VoiceNotificationService;
import com.voice.recording.service.VoiceTagService;
import com.voice.recording.service.VoiceRecordingService;
import jakarta.servlet.http.HttpSession;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.*;

@RestController
@RequestMapping("/api/admin")
@RequiredArgsConstructor
@CrossOrigin(originPatterns = "*", allowCredentials = "true")
public class AdminController {

    private final UserService userService;
    private final VoiceRecordingService voiceRecordingService;
    private final VoiceNotificationService voiceNotificationService;
    private final VoiceTagService voiceTagService;

    private Integer resolveCurrentUserId(HttpSession session, String headerUserId) {
        Object sessionUserId = session.getAttribute("userId");
        if (sessionUserId instanceof Integer) {
            return (Integer) sessionUserId;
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

    private User resolveCurrentUser(HttpSession session, String headerUserId) {
        Object sessionUser = session.getAttribute("user");
        if (sessionUser instanceof User) {
            return (User) sessionUser;
        }
        Integer userId = resolveCurrentUserId(session, headerUserId);
        if (userId == null) {
            return null;
        }
        User user = userService.getById(userId);
        if (user != null) {
            session.setAttribute("userId", user.getId());
            session.setAttribute("user", user);
        }
        return user;
    }

    private User requireAdmin(HttpSession session, String headerUserId) {
        User user = resolveCurrentUser(session, headerUserId);
        if (user == null) {
            throw new RuntimeException("未登录");
        }
        if (!"管理员".equals(user.getRole())) {
            throw new RuntimeException("无权限");
        }
        return user;
    }

    private LocalDateTime parseDateTimeOrNull(String value, boolean endOfDay) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String trimmed = value.trim();
        try {
            return LocalDateTime.parse(trimmed, DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"));
        } catch (Exception ignored) {
        }
        try {
            LocalDate date = LocalDate.parse(trimmed, DateTimeFormatter.ofPattern("yyyy-MM-dd"));
            return endOfDay ? LocalDateTime.of(date, LocalTime.MAX) : LocalDateTime.of(date, LocalTime.MIN);
        } catch (Exception ignored) {
        }
        return null;
    }

    private LambdaQueryWrapper<VoiceRecording> buildRecordingFilterWrapper(String startTime, String endTime, String keyword) {
        LambdaQueryWrapper<VoiceRecording> wrapper = new LambdaQueryWrapper<VoiceRecording>()
                .orderByDesc(VoiceRecording::getCreatedAt);

        LocalDateTime start = parseDateTimeOrNull(startTime, false);
        LocalDateTime end = parseDateTimeOrNull(endTime, true);
        if (start != null && end != null) {
            wrapper.between(VoiceRecording::getCreatedAt, start, end);
        } else if (start != null) {
            wrapper.ge(VoiceRecording::getCreatedAt, start);
        } else if (end != null) {
            wrapper.le(VoiceRecording::getCreatedAt, end);
        }

        if (keyword != null && !keyword.isBlank()) {
            String trimmed = keyword.trim();
            boolean isNumeric = trimmed.chars().allMatch(Character::isDigit);
            if (isNumeric) {
                wrapper.eq(VoiceRecording::getUserId, Integer.valueOf(trimmed));
            } else {
                wrapper.like(VoiceRecording::getName, trimmed).or().like(VoiceRecording::getContent, trimmed);
            }
        }

        return wrapper;
    }

    @GetMapping("/recordings")
    public Map<String, Object> listRecordings(
            HttpSession session,
            @RequestHeader(value = "X-User-Id", required = false) String headerUserId,
            @RequestParam(value = "page", required = false, defaultValue = "1") Integer page,
            @RequestParam(value = "pageSize", required = false, defaultValue = "10") Integer pageSize,
            @RequestParam(value = "startTime", required = false) String startTime,
            @RequestParam(value = "endTime", required = false) String endTime,
            @RequestParam(value = "keyword", required = false) String keyword
    ) {
        Map<String, Object> result = new HashMap<>();
        try {
            requireAdmin(session, headerUserId);
            Page<VoiceRecording> pageResult = voiceRecordingService.page(new Page<>(page, pageSize), buildRecordingFilterWrapper(startTime, endTime, keyword));

            Set<Integer> userIds = new LinkedHashSet<>();
            for (VoiceRecording item : pageResult.getRecords()) {
                if (item.getUserId() != null) {
                    userIds.add(item.getUserId());
                }
            }
            Map<Integer, User> usersById = new HashMap<>();
            if (!userIds.isEmpty()) {
                for (User u : userService.listByIds(userIds)) {
                    usersById.put(u.getId(), u);
                }
            }

            List<Map<String, Object>> data = new ArrayList<>();
            for (VoiceRecording item : pageResult.getRecords()) {
                Map<String, Object> row = new HashMap<>();
                row.put("id", item.getId());
                row.put("user_id", item.getUserId());
                User u = item.getUserId() == null ? null : usersById.get(item.getUserId());
                row.put("user_nickname", u == null ? "" : (u.getNickname() == null ? "" : u.getNickname()));
                row.put("name", item.getName());
                row.put("size", item.getSize());
                row.put("content", item.getContent());
                row.put("created_at", item.getCreatedAt());
                data.add(row);
            }

            result.put("success", true);
            result.put("data", data);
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

    private String csvEscape(String value) {
        if (value == null) {
            return "";
        }
        String escaped = value.replace("\"", "\"\"");
        return "\"" + escaped + "\"";
    }

    @PostMapping("/recordings/export")
    public ResponseEntity<byte[]> exportRecordings(
            @RequestBody Map<String, Object> body,
            HttpSession session,
            @RequestHeader(value = "X-User-Id", required = false) String headerUserId
    ) {
        requireAdmin(session, headerUserId);
        Object idsObj = body.get("ids");
        String startTime = body.get("startTime") == null ? null : String.valueOf(body.get("startTime"));
        String endTime = body.get("endTime") == null ? null : String.valueOf(body.get("endTime"));
        String keyword = body.get("keyword") == null ? null : String.valueOf(body.get("keyword"));

        List<VoiceRecording> recordings;
        if (idsObj instanceof List<?> idsListRaw && !idsListRaw.isEmpty()) {
            List<Integer> ids = new ArrayList<>();
            for (Object it : idsListRaw) {
                if (it == null) continue;
                ids.add(Integer.valueOf(String.valueOf(it)));
            }
            recordings = voiceRecordingService.listByIds(ids);
        } else {
            recordings = voiceRecordingService.list(buildRecordingFilterWrapper(startTime, endTime, keyword));
        }

        Set<Integer> userIds = new LinkedHashSet<>();
        for (VoiceRecording item : recordings) {
            if (item.getUserId() != null) {
                userIds.add(item.getUserId());
            }
        }
        Map<Integer, User> usersById = new HashMap<>();
        if (!userIds.isEmpty()) {
            for (User u : userService.listByIds(userIds)) {
                usersById.put(u.getId(), u);
            }
        }

        StringBuilder sb = new StringBuilder();
        sb.append("recording_id,user_id,user_nickname,audio_url,content,created_at").append("\n");
        for (VoiceRecording item : recordings) {
            User u = item.getUserId() == null ? null : usersById.get(item.getUserId());
            String nickname = u == null ? "" : (u.getNickname() == null ? "" : u.getNickname());
            String audioUrl = "/recordings/" + item.getId() + "/media";
            sb.append(item.getId()).append(",");
            sb.append(item.getUserId() == null ? "" : item.getUserId()).append(",");
            sb.append(csvEscape(nickname)).append(",");
            sb.append(csvEscape(audioUrl)).append(",");
            sb.append(csvEscape(item.getContent())).append(",");
            sb.append(csvEscape(item.getCreatedAt() == null ? "" : item.getCreatedAt().toString())).append("\n");
        }

        byte[] bytes = sb.toString().getBytes(StandardCharsets.UTF_8);
        String fileName = "recordings_export_" + System.currentTimeMillis() + ".csv";
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + fileName + "\"")
                .contentType(new MediaType("text", "csv", StandardCharsets.UTF_8))
                .body(bytes);
    }

    @GetMapping("/users")
    public Map<String, Object> listUsers(
            HttpSession session,
            @RequestHeader(value = "X-User-Id", required = false) String headerUserId,
            @RequestParam(value = "page", required = false, defaultValue = "1") Integer page,
            @RequestParam(value = "pageSize", required = false, defaultValue = "10") Integer pageSize,
            @RequestParam(value = "keyword", required = false) String keyword
    ) {
        Map<String, Object> result = new HashMap<>();
        try {
            requireAdmin(session, headerUserId);
            LambdaQueryWrapper<User> wrapper = new LambdaQueryWrapper<User>().orderByDesc(User::getCreatedAt);

            if (keyword != null && !keyword.isBlank()) {
                String trimmed = keyword.trim();
                boolean isNumeric = trimmed.chars().allMatch(Character::isDigit);
                if (isNumeric) {
                    wrapper.eq(User::getId, Integer.valueOf(trimmed));
                } else {
                    wrapper.and(w -> w.like(User::getNickname, trimmed).or().like(User::getPhone, trimmed));
                }
            }

            Page<User> pageResult = userService.page(new Page<>(page, pageSize), wrapper);

            List<Map<String, Object>> data = new ArrayList<>();
            for (User u : pageResult.getRecords()) {
                Map<String, Object> row = new HashMap<>();
                row.put("id", u.getId());
                row.put("nickname", u.getNickname());
                row.put("phone", u.getPhone());
                row.put("role", u.getRole());
                row.put("created_at", u.getCreatedAt());
                data.add(row);
            }

            result.put("success", true);
            result.put("data", data);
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

    @PostMapping("/users/{id}/message")
    public Map<String, Object> sendMessage(
            @PathVariable Integer id,
            @RequestBody Map<String, String> body,
            HttpSession session,
            @RequestHeader(value = "X-User-Id", required = false) String headerUserId
    ) {
        Map<String, Object> result = new HashMap<>();
        try {
            User admin = requireAdmin(session, headerUserId);
            String title = body.get("title");
            String content = body.get("content");
            if (content == null || content.isBlank()) {
                throw new RuntimeException("消息内容不能为空");
            }

            VoiceNotification notification = new VoiceNotification();
            notification.setUserId(id);
            notification.setSenderId(admin.getId());
            notification.setTitle(title == null ? "" : title.trim());
            notification.setContent(content.trim());
            notification.setReadFlag(0);
            voiceNotificationService.save(notification);

            result.put("success", true);
            result.put("message", "发送成功");
            return result;
        } catch (Exception e) {
            result.put("success", false);
            result.put("message", e.getMessage());
            return result;
        }
    }

    @GetMapping("/tags")
    public Map<String, Object> listTags(
            HttpSession session,
            @RequestHeader(value = "X-User-Id", required = false) String headerUserId
    ) {
        Map<String, Object> result = new HashMap<>();
        try {
            requireAdmin(session, headerUserId);
            List<VoiceTag> dictTags = voiceTagService.list(new LambdaQueryWrapper<VoiceTag>().orderByAsc(VoiceTag::getName));
            List<Map<String, Object>> data = new ArrayList<>();
            for (VoiceTag t : dictTags) {
                if (t.getName() == null || t.getName().isBlank()) {
                    continue;
                }
                Map<String, Object> row = new HashMap<>();
                row.put("name", t.getName().trim());
                row.put("count", 0);
                row.put("created_at", t.getCreatedAt());
                data.add(row);
            }
            result.put("success", true);
            result.put("data", data);
            return result;
        } catch (Exception e) {
            result.put("success", false);
            result.put("message", e.getMessage());
            result.put("data", new ArrayList<>());
            return result;
        }
    }

    @PostMapping("/tags")
    public Map<String, Object> addTag(
            @RequestBody Map<String, String> body,
            HttpSession session,
            @RequestHeader(value = "X-User-Id", required = false) String headerUserId
    ) {
        Map<String, Object> result = new HashMap<>();
        try {
            requireAdmin(session, headerUserId);
            String name = body.get("name");
            if (name == null || name.isBlank()) {
                throw new RuntimeException("标签不能为空");
            }
            String trimmed = name.trim();
            long exists = voiceTagService.count(new LambdaQueryWrapper<VoiceTag>().eq(VoiceTag::getName, trimmed));
            if (exists > 0) {
                throw new RuntimeException("标签已存在");
            }
            VoiceTag tag = new VoiceTag();
            tag.setName(trimmed);
            voiceTagService.save(tag);
            result.put("success", true);
            result.put("message", "新增成功");
            return result;
        } catch (Exception e) {
            result.put("success", false);
            result.put("message", e.getMessage());
            return result;
        }
    }

    @PostMapping("/tags/rename")
    public Map<String, Object> renameTag(
            @RequestBody Map<String, String> body,
            HttpSession session,
            @RequestHeader(value = "X-User-Id", required = false) String headerUserId
    ) {
        Map<String, Object> result = new HashMap<>();
        try {
            requireAdmin(session, headerUserId);
            String from = body.get("from");
            String to = body.get("to");
            if (from == null || from.isBlank() || to == null || to.isBlank()) {
                throw new RuntimeException("标签不能为空");
            }
            String fromTag = from.trim();
            String toTag = to.trim();
            if (fromTag.equals(toTag)) {
                throw new RuntimeException("新旧标签不能相同");
            }

            VoiceTag fromEntity = voiceTagService.getOne(new LambdaQueryWrapper<VoiceTag>().eq(VoiceTag::getName, fromTag));
            VoiceTag toEntity = voiceTagService.getOne(new LambdaQueryWrapper<VoiceTag>().eq(VoiceTag::getName, toTag));
            if (fromEntity != null) {
                if (toEntity == null) {
                    VoiceTag updateTag = new VoiceTag();
                    updateTag.setId(fromEntity.getId());
                    updateTag.setName(toTag);
                    voiceTagService.updateById(updateTag);
                } else {
                    voiceTagService.removeById(fromEntity.getId());
                }
            } else if (toEntity == null) {
                VoiceTag created = new VoiceTag();
                created.setName(toTag);
                voiceTagService.save(created);
            }
            result.put("success", true);
            result.put("message", "重命名成功");
            return result;
        } catch (Exception e) {
            result.put("success", false);
            result.put("message", e.getMessage());
            return result;
        }
    }

    @DeleteMapping("/tags")
    public Map<String, Object> deleteTag(
            @RequestParam("name") String name,
            HttpSession session,
            @RequestHeader(value = "X-User-Id", required = false) String headerUserId
    ) {
        Map<String, Object> result = new HashMap<>();
        try {
            requireAdmin(session, headerUserId);
            if (name == null || name.isBlank()) {
                throw new RuntimeException("标签不能为空");
            }
            String tag = name.trim();

            VoiceTag tagEntity = voiceTagService.getOne(new LambdaQueryWrapper<VoiceTag>().eq(VoiceTag::getName, tag));
            if (tagEntity != null) {
                voiceTagService.removeById(tagEntity.getId());
            }
            result.put("success", true);
            result.put("message", "删除成功");
            return result;
        } catch (Exception e) {
            result.put("success", false);
            result.put("message", e.getMessage());
            return result;
        }
    }
}
