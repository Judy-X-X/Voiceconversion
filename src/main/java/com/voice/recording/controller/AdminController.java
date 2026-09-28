package com.voice.recording.controller;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.voice.recording.config.SystemConfigStore;
import com.voice.recording.entity.*;
import com.voice.recording.service.*;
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
import java.util.stream.Collectors;

@RestController
@RequestMapping("/api/admin")
@RequiredArgsConstructor
@CrossOrigin(originPatterns = "*", allowCredentials = "true")
public class AdminController {

    private final UserService userService;
    private final VoiceRecordingService voiceRecordingService;
    private final VoiceNotificationService voiceNotificationService;
    private final VoiceTagService voiceTagService;
    private final SystemOperationLogService operationLogService;
    private final VoiceUserTagService voiceUserTagService;
    private final SystemConfigStore systemConfigStore;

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
                wrapper.and(w -> w.like(VoiceRecording::getName, trimmed).or().like(VoiceRecording::getContent, trimmed));
            }
        }

        return wrapper;
    }

    private void populateTagInfoForRecordings(List<VoiceRecording> recordings) {
        if (recordings == null || recordings.isEmpty()) return;
        List<Integer> recordingIds = recordings.stream().map(VoiceRecording::getId).filter(Objects::nonNull).collect(Collectors.toList());
        if (recordingIds.isEmpty()) return;

        List<VoiceUserTag> relations = voiceUserTagService.list(new LambdaQueryWrapper<VoiceUserTag>().in(VoiceUserTag::getRecordingId, recordingIds));
        Set<Integer> tagIds = relations.stream().map(VoiceUserTag::getTagId).filter(Objects::nonNull).collect(Collectors.toSet());
        Map<Integer, String> tagNameById = new HashMap<>();
        if (!tagIds.isEmpty()) {
            for (VoiceTag t : voiceTagService.listByIds(tagIds)) {
                if (t != null && t.getId() != null && t.getName() != null) {
                    tagNameById.put(t.getId(), t.getName());
                }
            }
        }

        Map<Integer, List<Integer>> idsByRec = new HashMap<>();
        Map<Integer, List<String>> namesByRec = new HashMap<>();
        for (VoiceUserTag rel : relations) {
            if (rel.getRecordingId() == null || rel.getTagId() == null) continue;
            idsByRec.computeIfAbsent(rel.getRecordingId(), k -> new ArrayList<>()).add(rel.getTagId());
            String name = tagNameById.get(rel.getTagId());
            if (name != null) {
                namesByRec.computeIfAbsent(rel.getRecordingId(), k -> new ArrayList<>()).add(name);
            }
        }

        for (VoiceRecording r : recordings) {
            if (r.getId() == null) continue;
            List<Integer> idList = idsByRec.get(r.getId());
            List<String> nameList = namesByRec.get(r.getId());
            r.setTagIds(idList == null ? Collections.emptyList() : idList);
            r.setTagList(nameList == null ? Collections.emptyList() : nameList);
        }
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
            User admin = requireAdmin(session, headerUserId);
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

            populateTagInfoForRecordings(pageResult.getRecords());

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
                row.put("audit_status", item.getAuditStatus());
                row.put("tags", item.getTags());
                row.put("tag_list", item.getTagList() == null ? Collections.emptyList() : item.getTagList());
                row.put("tag_ids", item.getTagIds() == null ? Collections.emptyList() : item.getTagIds());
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

    @GetMapping("/recordings/earliest-date")
    public Map<String, Object> getEarliestRecordingDate(
            HttpSession session,
            @RequestHeader(value = "X-User-Id", required = false) String headerUserId
    ) {
        Map<String, Object> result = new HashMap<>();
        try {
            requireAdmin(session, headerUserId);
            LambdaQueryWrapper<VoiceRecording> wrapper = new LambdaQueryWrapper<VoiceRecording>()
                    .select(VoiceRecording::getCreatedAt)
                    .orderByAsc(VoiceRecording::getCreatedAt);
            Page<VoiceRecording> pageResult = voiceRecordingService.page(new Page<>(1, 1), wrapper);
            VoiceRecording rec = pageResult.getRecords().isEmpty() ? null : pageResult.getRecords().get(0);
            String date = rec == null || rec.getCreatedAt() == null ? "" : rec.getCreatedAt().toLocalDate().toString();
            result.put("success", true);
            result.put("data", date);
            return result;
        } catch (Exception e) {
            result.put("success", false);
            result.put("message", e.getMessage());
            result.put("data", "");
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
        User admin = null;
        String errorMsg = null;
        boolean success = false;
        try {
            admin = requireAdmin(session, headerUserId);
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

            populateTagInfoForRecordings(recordings);

            StringBuilder sb = new StringBuilder();
            sb.append("recording_id,user_id,user_nickname,audio_url,content,tags,created_at").append("\n");
            for (VoiceRecording item : recordings) {
                User u = item.getUserId() == null ? null : usersById.get(item.getUserId());
                String nickname = u == null ? "" : (u.getNickname() == null ? "" : u.getNickname());
                String audioUrl = "/recordings/" + item.getId() + "/media";
                String tagText = item.getTagList() == null || item.getTagList().isEmpty() ? "" : String.join("|", item.getTagList());
                sb.append(item.getId()).append(",");
                sb.append(item.getUserId() == null ? "" : item.getUserId()).append(",");
                sb.append(csvEscape(nickname)).append(",");
                sb.append(csvEscape(audioUrl)).append(",");
                sb.append(csvEscape(item.getContent())).append(",");
                sb.append(csvEscape(tagText)).append(",");
                sb.append(csvEscape(item.getCreatedAt() == null ? "" : item.getCreatedAt().toString())).append("\n");
            }

            byte[] bytes = sb.toString().getBytes(StandardCharsets.UTF_8);
            String fileName = "recordings_export_" + System.currentTimeMillis() + ".csv";
            success = true;
            return ResponseEntity.ok()
                    .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + fileName + "\"")
                    .contentType(new MediaType("text", "csv", StandardCharsets.UTF_8))
                    .body(bytes);
        } catch (Exception e) {
            errorMsg = e.getMessage();
            throw e;
        } finally {
            operationLogService.log(admin, "导出录音", "管理员导出录音数据", "录音", null, success, errorMsg);
        }
    }

    @PostMapping("/recordings/{id}/delete")
    public Map<String, Object> deleteRecording(
            @PathVariable Integer id,
            HttpSession session,
            @RequestHeader(value = "X-User-Id", required = false) String headerUserId
    ) {
        Map<String, Object> result = new HashMap<>();
        User admin = null;
        String errorMsg = null;
        boolean success = false;
        try {
            admin = requireAdmin(session, headerUserId);
            voiceRecordingService.deleteRecording(id);
            voiceUserTagService.remove(new LambdaQueryWrapper<VoiceUserTag>().eq(VoiceUserTag::getRecordingId, id));
            success = true;
            result.put("success", true);
            result.put("message", "删除成功");
            return result;
        } catch (Exception e) {
            errorMsg = e.getMessage();
            result.put("success", false);
            result.put("message", e.getMessage());
            return result;
        } finally {
            operationLogService.log(admin, "删除录音", "管理员删除录音 ID=" + id, "录音", id, success, errorMsg);
        }
    }

    @GetMapping("/recordings/{id}/tags")
    public Map<String, Object> getRecordingTags(
            @PathVariable Integer id,
            HttpSession session,
            @RequestHeader(value = "X-User-Id", required = false) String headerUserId
    ) {
        Map<String, Object> result = new HashMap<>();
        try {
            requireAdmin(session, headerUserId);
            List<VoiceUserTag> relations = voiceUserTagService.list(new LambdaQueryWrapper<VoiceUserTag>().eq(VoiceUserTag::getRecordingId, id));
            Set<Integer> tagIds = relations.stream().map(VoiceUserTag::getTagId).filter(Objects::nonNull).collect(Collectors.toSet());
            Map<Integer, String> tagNameById = new HashMap<>();
            if (!tagIds.isEmpty()) {
                for (VoiceTag t : voiceTagService.listByIds(tagIds)) {
                    if (t != null && t.getId() != null) {
                        tagNameById.put(t.getId(), t.getName() == null ? "" : t.getName());
                    }
                }
            }
            List<Map<String, Object>> tags = new ArrayList<>();
            for (VoiceUserTag rel : relations) {
                Map<String, Object> row = new HashMap<>();
                row.put("tag_id", rel.getTagId());
                row.put("tag_name", tagNameById.getOrDefault(rel.getTagId(), ""));
                row.put("confidence", rel.getConfidence());
                row.put("remark", rel.getRemark());
                row.put("created_at", rel.getCreatedAt());
                tags.add(row);
            }
            result.put("success", true);
            result.put("data", tags);
            return result;
        } catch (Exception e) {
            result.put("success", false);
            result.put("message", e.getMessage());
            result.put("data", new ArrayList<>());
            return result;
        }
    }

    @PostMapping("/recordings/{id}/tags")
    public Map<String, Object> setRecordingTags(
            @PathVariable Integer id,
            @RequestBody Map<String, Object> body,
            HttpSession session,
            @RequestHeader(value = "X-User-Id", required = false) String headerUserId
    ) {
        Map<String, Object> result = new HashMap<>();
        User admin = null;
        String errorMsg = null;
        boolean success = false;
        try {
            admin = requireAdmin(session, headerUserId);
            VoiceRecording rec = voiceRecordingService.getById(id);
            if (rec == null) {
                throw new RuntimeException("录音不存在");
            }
            Object tagIdsObj = body.get("tag_ids");
            List<Integer> targetIds = new ArrayList<>();
            if (tagIdsObj instanceof List<?> rawList) {
                for (Object o : rawList) {
                    if (o == null) continue;
                    try {
                        targetIds.add(Integer.valueOf(String.valueOf(o).trim()));
                    } catch (Exception ignored) {
                    }
                }
            }
            Set<Integer> uniqueIds = new LinkedHashSet<>(targetIds);
            voiceUserTagService.remove(new LambdaQueryWrapper<VoiceUserTag>().eq(VoiceUserTag::getRecordingId, id));
            if (!uniqueIds.isEmpty()) {
                List<VoiceTag> tagList = voiceTagService.listByIds(uniqueIds);
                Map<Integer, VoiceTag> validById = new HashMap<>();
                for (VoiceTag t : tagList) {
                    if (t != null && t.getId() != null) validById.put(t.getId(), t);
                }
                LocalDateTime now = LocalDateTime.now();
                List<String> tagNames = new ArrayList<>();
                for (Integer tid : uniqueIds) {
                    if (!validById.containsKey(tid)) continue;
                    VoiceUserTag rel = new VoiceUserTag();
                    rel.setRecordingId(id);
                    rel.setTagId(tid);
                    rel.setUserId(admin.getId());
                    rel.setConfidence(100);
                    rel.setRemark("管理员打标");
                    rel.setCreatedAt(now);
                    rel.setUpdatedAt(now);
                    voiceUserTagService.save(rel);
                    String nm = validById.get(tid).getName();
                    if (nm != null) tagNames.add(nm);
                }
                String combined = String.join(",", tagNames);
                if (combined.length() > 512) combined = combined.substring(0, 512);
                VoiceRecording upd = new VoiceRecording();
                upd.setId(id);
                upd.setTags(combined);
                voiceRecordingService.updateById(upd);
            } else {
                VoiceRecording upd = new VoiceRecording();
                upd.setId(id);
                upd.setTags("");
                voiceRecordingService.updateById(upd);
            }
            success = true;
            result.put("success", true);
            result.put("message", "标签更新成功");
            return result;
        } catch (Exception e) {
            errorMsg = e.getMessage();
            result.put("success", false);
            result.put("message", e.getMessage());
            return result;
        } finally {
            operationLogService.log(admin, "录音打标签", "管理员为录音 ID=" + id + " 更新标签", "录音", id, success, errorMsg);
        }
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
                row.put("user_type", u.getUserType());
                row.put("status", u.getStatus());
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

    @PostMapping("/users/{id}/status")
    public Map<String, Object> updateUserStatus(
            @PathVariable Integer id,
            @RequestBody Map<String, String> body,
            HttpSession session,
            @RequestHeader(value = "X-User-Id", required = false) String headerUserId
    ) {
        Map<String, Object> result = new HashMap<>();
        User admin = null;
        String errorMsg = null;
        boolean success = false;
        try {
            admin = requireAdmin(session, headerUserId);
            User target = userService.getById(id);
            if (target == null) throw new RuntimeException("用户不存在");
            String status = body.get("status");
            if (status == null || (!"启用".equals(status) && !"禁用".equals(status))) {
                throw new RuntimeException("状态非法");
            }
            User upd = new User();
            upd.setId(id);
            upd.setStatus(status);
            userService.updateById(upd);
            success = true;
            result.put("success", true);
            result.put("message", "状态更新成功");
            return result;
        } catch (Exception e) {
            errorMsg = e.getMessage();
            result.put("success", false);
            result.put("message", e.getMessage());
            return result;
        } finally {
            operationLogService.log(admin, "修改用户状态", "管理员更新用户 ID=" + id + " 状态", "用户", id, success, errorMsg);
        }
    }

    @PostMapping("/users/{id}/role")
    public Map<String, Object> updateUserRole(
            @PathVariable Integer id,
            @RequestBody Map<String, String> body,
            HttpSession session,
            @RequestHeader(value = "X-User-Id", required = false) String headerUserId
    ) {
        Map<String, Object> result = new HashMap<>();
        User admin = null;
        String errorMsg = null;
        boolean success = false;
        String role = null;
        try {
            admin = requireAdmin(session, headerUserId);
            User target = userService.getById(id);
            if (target == null) throw new RuntimeException("用户不存在");
            role = body == null ? null : body.get("role");
            if (role == null || (!"管理员".equals(role) && !"普通用户".equals(role))) {
                throw new RuntimeException("角色非法");
            }
            User upd = new User();
            upd.setId(id);
            upd.setRole(role);
            userService.updateById(upd);
            success = true;
            result.put("success", true);
            result.put("message", "角色更新成功");
            return result;
        } catch (Exception e) {
            errorMsg = e.getMessage();
            result.put("success", false);
            result.put("message", e.getMessage());
            return result;
        } finally {
            operationLogService.log(admin, "修改用户角色", "管理员更新用户 ID=" + id + " 角色为 " + role, "用户", id, success, errorMsg);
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
        User admin = null;
        String errorMsg = null;
        boolean success = false;
        try {
            admin = requireAdmin(session, headerUserId);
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

            success = true;
            result.put("success", true);
            result.put("message", "发送成功");
            return result;
        } catch (Exception e) {
            errorMsg = e.getMessage();
            result.put("success", false);
            result.put("message", e.getMessage());
            return result;
        } finally {
            operationLogService.log(admin, "发送站内信", "管理员给用户 ID=" + id + " 发送站内信", "通知", id, success, errorMsg);
        }
    }

    @PostMapping("/announcement/broadcast")
    public Map<String, Object> broadcastAnnouncement(
            @RequestBody Map<String, String> body,
            HttpSession session,
            @RequestHeader(value = "X-User-Id", required = false) String headerUserId
    ) {
        Map<String, Object> result = new HashMap<>();
        User admin = null;
        String errorMsg = null;
        boolean success = false;
        int affected = 0;
        try {
            admin = requireAdmin(session, headerUserId);
            String title = body.get("title");
            String content = body.get("content");
            String persistent = body.get("persistent");
            if (content == null || content.isBlank()) {
                throw new RuntimeException("公告内容不能为空");
            }
            String trimmedTitle = title == null ? "" : title.trim();
            String trimmedContent = content.trim();

            List<User> users = userService.list(new LambdaQueryWrapper<User>().eq(User::getStatus, "启用"));
            LocalDateTime now = LocalDateTime.now();
            for (User u : users) {
                if (u == null || u.getId() == null) continue;
                VoiceNotification n = new VoiceNotification();
                n.setUserId(u.getId());
                n.setSenderId(admin.getId());
                n.setTitle((trimmedTitle.isEmpty() ? "系统公告" : trimmedTitle));
                n.setContent(trimmedContent);
                n.setReadFlag(0);
                n.setCreatedAt(now);
                voiceNotificationService.save(n);
                affected++;
            }

            if (!"false".equalsIgnoreCase(persistent)) {
                Map<String, String> updates = new HashMap<>();
                updates.put("system_announcement_title", trimmedTitle.isEmpty() ? "系统公告" : trimmedTitle);
                updates.put("system_announcement_content", trimmedContent);
                updates.put("system_announcement_enabled", "1");
                systemConfigStore.update(updates);
            }

            success = true;
            result.put("success", true);
            result.put("message", "广播成功，共推送 " + affected + " 位用户");
            result.put("count", affected);
            return result;
        } catch (Exception e) {
            errorMsg = e.getMessage();
            result.put("success", false);
            result.put("message", e.getMessage());
            return result;
        } finally {
            operationLogService.log(admin, "下发公告", "管理员下发系统公告，影响 " + affected + " 位用户", "通知", null, success, errorMsg);
        }
    }

    @GetMapping("/config")
    public Map<String, Object> getSystemConfig(
            HttpSession session,
            @RequestHeader(value = "X-User-Id", required = false) String headerUserId
    ) {
        Map<String, Object> result = new HashMap<>();
        try {
            requireAdmin(session, headerUserId);
            Map<String, String> config = systemConfigStore.getAll();
            result.put("success", true);
            result.put("data", config);
            return result;
        } catch (Exception e) {
            result.put("success", false);
            result.put("message", e.getMessage());
            result.put("data", new HashMap<>());
            return result;
        }
    }

    @PostMapping("/config")
    public Map<String, Object> updateSystemConfig(
            @RequestBody Map<String, String> body,
            HttpSession session,
            @RequestHeader(value = "X-User-Id", required = false) String headerUserId
    ) {
        Map<String, Object> result = new HashMap<>();
        User admin = null;
        String errorMsg = null;
        boolean success = false;
        try {
            admin = requireAdmin(session, headerUserId);
            Map<String, String> updates = new HashMap<>();
            if (body != null) {
                for (Map.Entry<String, String> e : body.entrySet()) {
                    String k = e.getKey();
                    if (k == null) continue;
                    String trimmed = k.trim();
                    if (trimmed.isEmpty()) continue;
                    updates.put(trimmed, e.getValue() == null ? "" : e.getValue());
                }
            }
            systemConfigStore.update(updates);
            success = true;
            result.put("success", true);
            result.put("message", "系统配置更新成功");
            result.put("data", systemConfigStore.getAll());
            return result;
        } catch (Exception e) {
            errorMsg = e.getMessage();
            result.put("success", false);
            result.put("message", e.getMessage());
            return result;
        } finally {
            StringBuilder sb = new StringBuilder();
            if (body != null) {
                for (Map.Entry<String, String> en : body.entrySet()) {
                    if (sb.length() > 0) sb.append(",");
                    sb.append(en.getKey()).append("=").append(en.getValue() == null ? "" : "*".repeat(Math.min(6, en.getValue().length())));
                }
            }
            operationLogService.log(admin, "修改系统配置", "管理员更新系统配置: " + sb, "系统", null, success, errorMsg);
        }
    }

    @GetMapping("/operation-logs")
    public Map<String, Object> listOperationLogs(
            HttpSession session,
            @RequestHeader(value = "X-User-Id", required = false) String headerUserId,
            @RequestParam(value = "page", required = false, defaultValue = "1") Integer page,
            @RequestParam(value = "pageSize", required = false, defaultValue = "10") Integer pageSize,
            @RequestParam(value = "startTime", required = false) String startTime,
            @RequestParam(value = "endTime", required = false) String endTime,
            @RequestParam(value = "operationType", required = false) String operationType,
            @RequestParam(value = "keyword", required = false) String keyword
    ) {
        Map<String, Object> result = new HashMap<>();
        try {
            requireAdmin(session, headerUserId);
            LambdaQueryWrapper<SystemOperationLog> wrapper = new LambdaQueryWrapper<SystemOperationLog>().orderByDesc(SystemOperationLog::getCreatedAt);
            LocalDateTime start = parseDateTimeOrNull(startTime, false);
            LocalDateTime end = parseDateTimeOrNull(endTime, true);
            if (start != null && end != null) {
                wrapper.between(SystemOperationLog::getCreatedAt, start, end);
            } else if (start != null) {
                wrapper.ge(SystemOperationLog::getCreatedAt, start);
            } else if (end != null) {
                wrapper.le(SystemOperationLog::getCreatedAt, end);
            }
            if (operationType != null && !operationType.isBlank()) {
                wrapper.eq(SystemOperationLog::getOperationType, operationType.trim());
            }
            if (keyword != null && !keyword.isBlank()) {
                String kw = keyword.trim();
                wrapper.and(w -> w.like(SystemOperationLog::getUsername, kw)
                        .or().like(SystemOperationLog::getOperationDesc, kw)
                        .or().like(SystemOperationLog::getTargetType, kw)
                        .or().like(SystemOperationLog::getIpAddress, kw));
            }
            Page<SystemOperationLog> pageResult = operationLogService.page(new Page<>(page, pageSize), wrapper);
            List<Map<String, Object>> data = new ArrayList<>();
            for (SystemOperationLog l : pageResult.getRecords()) {
                Map<String, Object> row = new HashMap<>();
                row.put("id", l.getId());
                row.put("user_id", l.getUserId());
                row.put("username", l.getUsername());
                row.put("operation_type", l.getOperationType());
                row.put("operation_desc", l.getOperationDesc());
                row.put("target_type", l.getTargetType());
                row.put("target_id", l.getTargetId());
                row.put("ip_address", l.getIpAddress());
                row.put("user_agent", l.getUserAgent());
                row.put("status", l.getStatus());
                row.put("error_msg", l.getErrorMsg());
                row.put("created_at", l.getCreatedAt());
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

    @GetMapping("/operation-logs/earliest-date")
    public Map<String, Object> getEarliestOperationLogDate(
            HttpSession session,
            @RequestHeader(value = "X-User-Id", required = false) String headerUserId
    ) {
        Map<String, Object> result = new HashMap<>();
        try {
            requireAdmin(session, headerUserId);
            LambdaQueryWrapper<SystemOperationLog> wrapper = new LambdaQueryWrapper<SystemOperationLog>()
                    .select(SystemOperationLog::getCreatedAt)
                    .orderByAsc(SystemOperationLog::getCreatedAt);
            Page<SystemOperationLog> pageResult = operationLogService.page(new Page<>(1, 1), wrapper);
            SystemOperationLog log = pageResult.getRecords().isEmpty() ? null : pageResult.getRecords().get(0);
            String date = log == null || log.getCreatedAt() == null ? "" : log.getCreatedAt().toLocalDate().toString();
            result.put("success", true);
            result.put("data", date);
            return result;
        } catch (Exception e) {
            result.put("success", false);
            result.put("message", e.getMessage());
            result.put("data", "");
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
            List<VoiceUserTag> allRelations = voiceUserTagService.list();
            Map<Integer, Integer> cntByTagId = new HashMap<>();
            Set<String> seen = new HashSet<>();
            for (VoiceUserTag r : allRelations) {
                if (r.getRecordingId() == null || r.getTagId() == null) continue;
                String key = r.getRecordingId() + "_" + r.getTagId();
                if (seen.contains(key)) continue;
                seen.add(key);
                cntByTagId.merge(r.getTagId(), 1, Integer::sum);
            }
            List<Map<String, Object>> data = new ArrayList<>();
            for (VoiceTag t : dictTags) {
                if (t.getName() == null || t.getName().isBlank()) {
                    continue;
                }
                Map<String, Object> row = new HashMap<>();
                row.put("id", t.getId());
                row.put("name", t.getName().trim());
                row.put("count", cntByTagId.getOrDefault(t.getId(), 0));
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
        User admin = null;
        String errorMsg = null;
        boolean success = false;
        String tagName = null;
        try {
            admin = requireAdmin(session, headerUserId);
            String name = body.get("name");
            if (name == null || name.isBlank()) {
                throw new RuntimeException("标签不能为空");
            }
            String trimmed = name.trim();
            tagName = trimmed;
            long exists = voiceTagService.count(new LambdaQueryWrapper<VoiceTag>().eq(VoiceTag::getName, trimmed));
            if (exists > 0) {
                throw new RuntimeException("标签已存在");
            }
            VoiceTag tag = new VoiceTag();
            tag.setName(trimmed);
            voiceTagService.save(tag);
            success = true;
            result.put("success", true);
            result.put("message", "新增成功");
            return result;
        } catch (Exception e) {
            errorMsg = e.getMessage();
            result.put("success", false);
            result.put("message", e.getMessage());
            return result;
        } finally {
            operationLogService.log(admin, "新增标签", "管理员新增标签: " + tagName, "标签", null, success, errorMsg);
        }
    }

    @PostMapping("/tags/rename")
    public Map<String, Object> renameTag(
            @RequestBody Map<String, String> body,
            HttpSession session,
            @RequestHeader(value = "X-User-Id", required = false) String headerUserId
    ) {
        Map<String, Object> result = new HashMap<>();
        User admin = null;
        String errorMsg = null;
        boolean success = false;
        try {
            admin = requireAdmin(session, headerUserId);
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
                    List<VoiceUserTag> fromRels = voiceUserTagService.list(new LambdaQueryWrapper<VoiceUserTag>().eq(VoiceUserTag::getTagId, fromEntity.getId()));
                    Set<String> existing = new HashSet<>();
                    for (VoiceUserTag r : voiceUserTagService.list(new LambdaQueryWrapper<VoiceUserTag>().eq(VoiceUserTag::getTagId, toEntity.getId()))) {
                        if (r.getRecordingId() != null) existing.add(r.getRecordingId() + "_" + r.getUserId());
                    }
                    for (VoiceUserTag rel : fromRels) {
                        String key = rel.getRecordingId() + "_" + rel.getUserId();
                        if (existing.contains(key)) continue;
                        VoiceUserTag nr = new VoiceUserTag();
                        nr.setRecordingId(rel.getRecordingId());
                        nr.setUserId(rel.getUserId());
                        nr.setTagId(toEntity.getId());
                        nr.setConfidence(rel.getConfidence());
                        nr.setRemark(rel.getRemark());
                        nr.setCreatedAt(rel.getCreatedAt());
                        nr.setUpdatedAt(LocalDateTime.now());
                        voiceUserTagService.save(nr);
                    }
                    voiceUserTagService.remove(new LambdaQueryWrapper<VoiceUserTag>().eq(VoiceUserTag::getTagId, fromEntity.getId()));
                    voiceTagService.removeById(fromEntity.getId());
                }
            } else if (toEntity == null) {
                VoiceTag created = new VoiceTag();
                created.setName(toTag);
                voiceTagService.save(created);
            }
            success = true;
            result.put("success", true);
            result.put("message", "重命名成功");
            return result;
        } catch (Exception e) {
            errorMsg = e.getMessage();
            result.put("success", false);
            result.put("message", e.getMessage());
            return result;
        } finally {
            operationLogService.log(admin, "编辑标签", "管理员重命名标签 " + body.get("from") + " -> " + body.get("to"), "标签", null, success, errorMsg);
        }
    }

    @DeleteMapping("/tags")
    public Map<String, Object> deleteTag(
            @RequestParam("name") String name,
            HttpSession session,
            @RequestHeader(value = "X-User-Id", required = false) String headerUserId
    ) {
        Map<String, Object> result = new HashMap<>();
        User admin = null;
        String errorMsg = null;
        boolean success = false;
        Integer tagId = null;
        try {
            admin = requireAdmin(session, headerUserId);
            if (name == null || name.isBlank()) {
                throw new RuntimeException("标签不能为空");
            }
            String tag = name.trim();

            VoiceTag tagEntity = voiceTagService.getOne(new LambdaQueryWrapper<VoiceTag>().eq(VoiceTag::getName, tag));
            if (tagEntity != null) {
                tagId = tagEntity.getId();
                voiceUserTagService.remove(new LambdaQueryWrapper<VoiceUserTag>().eq(VoiceUserTag::getTagId, tagEntity.getId()));
                voiceTagService.removeById(tagEntity.getId());
            }
            success = true;
            result.put("success", true);
            result.put("message", "删除成功");
            return result;
        } catch (Exception e) {
            errorMsg = e.getMessage();
            result.put("success", false);
            result.put("message", e.getMessage());
            return result;
        } finally {
            operationLogService.log(admin, "删除标签", "管理员删除标签: " + name, "标签", tagId, success, errorMsg);
        }
    }
}
