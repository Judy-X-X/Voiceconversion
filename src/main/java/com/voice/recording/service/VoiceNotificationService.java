package com.voice.recording.service;

import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.voice.recording.entity.VoiceNotification;
import com.voice.recording.mapper.VoiceNotificationMapper;
import org.springframework.stereotype.Service;

@Service
public class VoiceNotificationService extends ServiceImpl<VoiceNotificationMapper, VoiceNotification> {
}
