package com.voice.recording.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Data;
import java.time.LocalDateTime;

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

    @TableField(exist = false)
    @JsonProperty("user_nickname")
    private String userNickname;
    
    @JsonProperty("created_at")
    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private LocalDateTime createdAt;
}
