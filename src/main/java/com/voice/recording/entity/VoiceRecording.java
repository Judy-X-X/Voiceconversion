package com.voice.recording.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Data;
import java.time.LocalDateTime;
import java.util.List;

@Data
@TableName("voice_recordings")
public class VoiceRecording {
    @TableId(type = IdType.AUTO)
    private Integer id;
    
    @JsonProperty("user_id")
    private Integer userId;
    
    private String name;
    private String filename;
    private String filepath;
    private Integer size;
    private String content;

    private String tags;

    @JsonProperty("audit_status")
    private String auditStatus;

    @JsonProperty("reject_reason")
    private String rejectReason;

    @JsonProperty("audited_by")
    private Integer auditedBy;

    @JsonProperty("audited_at")
    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private LocalDateTime auditedAt;

    @TableField(exist = false)
    @JsonProperty("user_nickname")
    private String userNickname;

    @TableField(exist = false)
    @JsonInclude(JsonInclude.Include.ALWAYS)
    @JsonProperty("tag_list")
    private List<String> tagList;

    @TableField(exist = false)
    @JsonInclude(JsonInclude.Include.ALWAYS)
    @JsonProperty("tag_ids")
    private List<Integer> tagIds;
    
    @JsonProperty("created_at")
    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private LocalDateTime createdAt;

    public Integer getId() { return id; }
    public void setId(Integer id) { this.id = id; }

    public Integer getUserId() { return userId; }
    public void setUserId(Integer userId) { this.userId = userId; }

    public String getName() { return name; }
    public void setName(String name) { this.name = name; }

    public String getFilename() { return filename; }
    public void setFilename(String filename) { this.filename = filename; }

    public String getFilepath() { return filepath; }
    public void setFilepath(String filepath) { this.filepath = filepath; }

    public Integer getSize() { return size; }
    public void setSize(Integer size) { this.size = size; }

    public String getContent() { return content; }
    public void setContent(String content) { this.content = content; }

    public String getTags() { return tags; }
    public void setTags(String tags) { this.tags = tags; }

    public String getAuditStatus() { return auditStatus; }
    public void setAuditStatus(String auditStatus) { this.auditStatus = auditStatus; }

    public String getRejectReason() { return rejectReason; }
    public void setRejectReason(String rejectReason) { this.rejectReason = rejectReason; }

    public Integer getAuditedBy() { return auditedBy; }
    public void setAuditedBy(Integer auditedBy) { this.auditedBy = auditedBy; }

    public LocalDateTime getAuditedAt() { return auditedAt; }
    public void setAuditedAt(LocalDateTime auditedAt) { this.auditedAt = auditedAt; }

    public String getUserNickname() { return userNickname; }
    public void setUserNickname(String userNickname) { this.userNickname = userNickname; }

    public List<String> getTagList() { return tagList; }
    public void setTagList(List<String> tagList) { this.tagList = tagList; }

    public List<Integer> getTagIds() { return tagIds; }
    public void setTagIds(List<Integer> tagIds) { this.tagIds = tagIds; }

    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
}
