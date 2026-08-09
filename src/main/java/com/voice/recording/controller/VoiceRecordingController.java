package com.voice.recording.controller;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.voice.recording.config.SystemConfigStore;
import com.voice.recording.entity.User;
import com.voice.recording.entity.VoiceRecording;
import com.voice.recording.entity.VoiceTag;
import com.voice.recording.entity.VoiceUserTag;
import com.voice.recording.service.UserService;
import com.voice.recording.service.VoiceRecordingService;
import com.voice.recording.service.VoiceTagService;
import com.voice.recording.service.VoiceUserTagService;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import jakarta.servlet.http.HttpSession;
import java.util.ArrayList;
import java.io.File;
import java.time.LocalDateTime;
import java.nio.file.Files;
import java.util.*;
import java.util.stream.Collectors;

@RestController
@RequestMapping("/")
@RequiredArgsConstructor
@CrossOrigin(originPatterns = "*", allowCredentials = "true")
public class VoiceRecordingController implements WebMvcConfigurer {

    private final VoiceRecordingService voiceRecordingService;
    private final UserService userService;
    private final VoiceUserTagService voiceUserTagService;
    private final VoiceTagService voiceTagService;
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

    private List<Integer> parseTagIds(String raw) {
        if (raw == null || raw.isBlank()) {
            return Collections.emptyList();
        }
        String[] parts = raw.split("[,，\\s]+");
        List<Integer> ids = new ArrayList<>();
        for (String p : parts) {
            if (p == null) continue;
            String s = p.trim();
            if (s.isEmpty()) continue;
            try {
                ids.add(Integer.valueOf(s));
            } catch (Exception ignored) {
            }
        }
        return ids;
    }

    private void applyTagIdsToRecording(Integer recordingId, List<Integer> tagIds, User actor, String remark) {
        if (recordingId == null) {
            throw new RuntimeException("录音不存在");
        }
        Set<Integer> uniqueIds = new LinkedHashSet<>(tagIds == null ? Collections.emptyList() : tagIds);
        voiceUserTagService.remove(new LambdaQueryWrapper<VoiceUserTag>().eq(VoiceUserTag::getRecordingId, recordingId));

        LocalDateTime now = LocalDateTime.now();
        List<String> tagNames = new ArrayList<>();
        if (!uniqueIds.isEmpty()) {
            List<VoiceTag> tagList = voiceTagService.listByIds(uniqueIds);
            Map<Integer, VoiceTag> validById = new HashMap<>();
            for (VoiceTag t : tagList) {
                if (t != null && t.getId() != null) validById.put(t.getId(), t);
            }
            for (Integer tid : uniqueIds) {
                VoiceTag t = validById.get(tid);
                if (t == null) continue;
                VoiceUserTag rel = new VoiceUserTag();
                rel.setRecordingId(recordingId);
                rel.setTagId(tid);
                rel.setUserId(actor == null ? null : actor.getId());
                rel.setConfidence(100);
                rel.setRemark(remark);
                rel.setCreatedAt(now);
                rel.setUpdatedAt(now);
                voiceUserTagService.save(rel);
                if (t.getName() != null) tagNames.add(t.getName());
            }
        }

        String combined = String.join(",", tagNames);
        if (combined.length() > 512) combined = combined.substring(0, 512);
        VoiceRecording upd = new VoiceRecording();
        upd.setId(recordingId);
        upd.setTags(combined);
        voiceRecordingService.updateById(upd);
    }

    @Override
    public void addResourceHandlers(ResourceHandlerRegistry registry) {
        String userDir = System.getProperty("user.dir");
        String uploadPath;
        if (userDir.endsWith("backend")) {
            uploadPath = "file:" + userDir + "/uploads/";
        } else {
            uploadPath = "file:" + userDir + "/backend/uploads/";
        }
        System.out.println("静态资源路径: " + uploadPath);
        registry.addResourceHandler("/uploads/**")
                .addResourceLocations(uploadPath);
    }

    @GetMapping("/system/announcement")
    public Map<String, Object> getSystemAnnouncement() {
        Map<String, Object> result = new HashMap<>();
        try {
            Map<String, String> cfg = systemConfigStore.getAll();
            Map<String, Object> data = new HashMap<>();
            String enabled = cfg.get("system_announcement_enabled");
            boolean show = "1".equals(enabled) || "true".equalsIgnoreCase(enabled);
            data.put("enabled", show);
            data.put("title", cfg.getOrDefault("system_announcement_title", ""));
            data.put("content", cfg.getOrDefault("system_announcement_content", ""));
            result.put("success", true);
            result.put("data", data);
            return result;
        } catch (Exception e) {
            result.put("success", false);
            result.put("message", e.getMessage());
            result.put("data", new HashMap<>());
            return result;
        }
    }

    @GetMapping("/tags")
    public Map<String, Object> listPublicTags() {
        Map<String, Object> result = new HashMap<>();
        try {
            List<VoiceTag> dictTags = voiceTagService.list(new LambdaQueryWrapper<VoiceTag>().orderByAsc(VoiceTag::getName));
            List<Map<String, Object>> data = new ArrayList<>();
            for (VoiceTag t : dictTags) {
                if (t == null || t.getId() == null || t.getName() == null || t.getName().isBlank()) {
                    continue;
                }
                Map<String, Object> row = new HashMap<>();
                row.put("id", t.getId());
                row.put("name", t.getName().trim());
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
    public Map<String, Object> createPublicTag(
            @RequestBody Map<String, String> body,
            HttpSession session,
            @RequestHeader(value = "X-User-Id", required = false) String headerUserId
    ) {
        Map<String, Object> result = new HashMap<>();
        try {
            User user = resolveCurrentUser(session, headerUserId);
            if (user == null) {
                throw new RuntimeException("未登录");
            }
            String name = body == null ? null : body.get("name");
            if (name == null || name.isBlank()) {
                throw new RuntimeException("标签不能为空");
            }
            String trimmed = name.trim();
            if (trimmed.length() > 64) {
                trimmed = trimmed.substring(0, 64);
            }

            VoiceTag exists = voiceTagService.getOne(new LambdaQueryWrapper<VoiceTag>().eq(VoiceTag::getName, trimmed));
            VoiceTag tag = exists;
            if (tag == null) {
                VoiceTag created = new VoiceTag();
                created.setName(trimmed);
                voiceTagService.save(created);
                tag = voiceTagService.getOne(new LambdaQueryWrapper<VoiceTag>().eq(VoiceTag::getName, trimmed));
            }

            Map<String, Object> data = new HashMap<>();
            if (tag != null) {
                data.put("id", tag.getId());
                data.put("name", tag.getName());
            }
            result.put("success", true);
            result.put("data", data);
            result.put("message", "新增成功");
            return result;
        } catch (Exception e) {
            result.put("success", false);
            result.put("message", e.getMessage());
            result.put("data", new HashMap<>());
            return result;
        }
    }

    @PostMapping("/upload")
    public Map<String, Object> upload(@RequestParam("name") String name,
                                      @RequestParam("audio") MultipartFile file,
                                      @RequestParam(value = "tag_ids", required = false) String tagIds,
                                      HttpSession session,
                                      @RequestHeader(value = "X-User-Id", required = false) String headerUserId) {
        try {
            User user = resolveCurrentUser(session, headerUserId);
            if (user == null) {
                Map<String, Object> error = new HashMap<>();
                error.put("success", false);
                error.put("message", "未登录");
                return error;
            }

            Integer userId = user.getId();
            VoiceRecording recording = voiceRecordingService.uploadRecording(userId, name, file);
            if (recording != null && recording.getId() != null) {
                List<Integer> parsed = parseTagIds(tagIds);
                if (!parsed.isEmpty()) {
                    applyTagIdsToRecording(recording.getId(), parsed, user, "用户打标");
                }
            }
            Map<String, Object> result = new HashMap<>();
            result.put("id", recording.getId());
            result.put("name", recording.getName());
            result.put("filename", recording.getFilename());
            result.put("size", recording.getSize());
            result.put("message", "文件已保存");
            result.put("success", true);
            return result;
        } catch (Exception e) {
            Map<String, Object> error = new HashMap<>();
            error.put("success", false);
            error.put("message", "上传失败: " + e.getMessage());
            return error;
        }
    }

    @PostMapping("/recordings/{id}/tags")
    public Map<String, Object> setRecordingTagsForUser(
            @PathVariable Integer id,
            @RequestBody Map<String, Object> body,
            HttpSession session,
            @RequestHeader(value = "X-User-Id", required = false) String headerUserId
    ) {
        Map<String, Object> result = new HashMap<>();
        try {
            User user = resolveCurrentUser(session, headerUserId);
            if (user == null) {
                throw new RuntimeException("未登录");
            }
            VoiceRecording rec = voiceRecordingService.getById(id);
            if (rec == null) {
                throw new RuntimeException("录音不存在");
            }
            boolean admin = "管理员".equals(user.getRole());
            if (!admin && (rec.getUserId() == null || !rec.getUserId().equals(user.getId()))) {
                throw new RuntimeException("无权限操作该录音");
            }

            Object tagIdsObj = body == null ? null : body.get("tag_ids");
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

            if (targetIds.size() > 20) {
                targetIds = targetIds.subList(0, 20);
            }
            applyTagIdsToRecording(id, targetIds, user, admin ? "管理员打标" : "用户打标");
            result.put("success", true);
            result.put("message", "标签更新成功");
            return result;
        } catch (Exception e) {
            result.put("success", false);
            result.put("message", e.getMessage());
            return result;
        }
    }

    @GetMapping("/recordings")
    public List<VoiceRecording> getRecordings(
            HttpSession session,
            @RequestHeader(value = "X-User-Id", required = false) String headerUserId
    ) {
        User user = resolveCurrentUser(session, headerUserId);
        if (user == null) {
            return new ArrayList<>();
        }
        List<VoiceRecording> recordings;
        if ("管理员".equals(user.getRole())) {
            recordings = voiceRecordingService.getUserRecordings(null);
        } else {
            recordings = voiceRecordingService.getUserRecordings(user.getId());
        }

        if (recordings.isEmpty()) {
            return recordings;
        }

        if ("管理员".equals(user.getRole())) {
            List<Integer> userIds = new ArrayList<>();
            for (VoiceRecording r : recordings) {
                if (r.getUserId() != null && !userIds.contains(r.getUserId())) {
                    userIds.add(r.getUserId());
                }
            }
            Map<Integer, User> usersById = new HashMap<>();
            if (!userIds.isEmpty()) {
                for (User u : userService.listByIds(userIds)) {
                    usersById.put(u.getId(), u);
                }
            }
            for (VoiceRecording r : recordings) {
                User owner = r.getUserId() == null ? null : usersById.get(r.getUserId());
                String nickname = owner == null ? "" : (owner.getNickname() == null || owner.getNickname().isBlank() ? owner.getUsername() : owner.getNickname());
                r.setUserNickname(nickname);
            }
        } else {
            String nickname = user.getNickname() == null || user.getNickname().isBlank() ? user.getUsername() : user.getNickname();
            for (VoiceRecording r : recordings) {
                r.setUserNickname(nickname);
            }
        }

        populateTagInfoForRecordings(recordings);

        return recordings;
    }

    @GetMapping("/recordings/{id}/media")
    public ResponseEntity<Resource> getRecordingMedia(@PathVariable Integer id) {
        try {
            File audioFile = voiceRecordingService.getPlayableAudioFile(id);
            MediaType mediaType = MediaType.APPLICATION_OCTET_STREAM;
            String detectedType = Files.probeContentType(audioFile.toPath());
            if (detectedType != null && !detectedType.isBlank()) {
                mediaType = MediaType.parseMediaType(detectedType);
            } else if (audioFile.getName().toLowerCase().endsWith(".mp3")) {
                mediaType = MediaType.parseMediaType("audio/mpeg");
            }

            return ResponseEntity.ok()
                    .header(HttpHeaders.CONTENT_DISPOSITION, "inline; filename=\"" + audioFile.getName() + "\"")
                    .contentLength(audioFile.length())
                    .contentType(mediaType)
                    .body(new FileSystemResource(audioFile));
        } catch (Exception e) {
            return ResponseEntity.notFound().build();
        }
    }

    @PutMapping("/recordings/{id}")
    public Map<String, String> updateName(@PathVariable Integer id,
                                          @RequestBody Map<String, String> body) {
        voiceRecordingService.updateRecordingName(id, body.get("name"));
        Map<String, String> result = new HashMap<>();
        result.put("message", "名称更新成功");
        return result;
    }

    @PutMapping("/recordings/{id}/content")
    public Map<String, Object> updateContent(@PathVariable Integer id,
                                             @RequestBody Map<String, String> body) {
        try {
            voiceRecordingService.updateRecordingContent(id, body.get("content"));
            Map<String, Object> result = new HashMap<>();
            result.put("success", true);
            result.put("message", "内容更新成功");
            return result;
        } catch (Exception e) {
            Map<String, Object> error = new HashMap<>();
            error.put("success", false);
            error.put("error", e.getMessage());
            return error;
        }
    }

    @DeleteMapping("/recordings/{id}")
    public Map<String, Object> deleteRecording(@PathVariable Integer id) {
        try {
            voiceRecordingService.deleteRecording(id);
            voiceUserTagService.remove(new LambdaQueryWrapper<VoiceUserTag>().eq(VoiceUserTag::getRecordingId, id));
            Map<String, Object> result = new HashMap<>();
            result.put("success", true);
            result.put("message", "录音删除成功");
            return result;
        } catch (Exception e) {
            Map<String, Object> error = new HashMap<>();
            error.put("success", false);
            error.put("error", e.getMessage());
            return error;
        }
    }

    @PostMapping("/recordings/{id}/transcribe")
    public Map<String, Object> transcribe(@PathVariable Integer id) {
        try {
            String text = voiceRecordingService.transcribeRecording(id);
            Map<String, Object> result = new HashMap<>();
            result.put("success", true);
            result.put("text", text);
            return result;
        } catch (Exception e) {
            Map<String, Object> error = new HashMap<>();
            error.put("success", false);
            error.put("error", e.getMessage());
            return error;
        }
    }
}
