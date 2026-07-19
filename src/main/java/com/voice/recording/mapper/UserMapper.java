package com.voice.recording.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.voice.recording.entity.User;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface UserMapper extends BaseMapper<User> {
}
