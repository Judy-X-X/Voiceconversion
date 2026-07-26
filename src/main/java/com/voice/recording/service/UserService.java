package com.voice.recording.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.voice.recording.entity.User;
import com.voice.recording.mapper.UserMapper;
import org.springframework.stereotype.Service;

import java.util.Map;

@Service
public class UserService extends ServiceImpl<UserMapper, User> {

    public User login(String username, String password) {
        LambdaQueryWrapper<User> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(User::getUsername, username)
                .eq(User::getPassword, password);
        return this.getOne(wrapper);
    }

    public User register(String username, String password, String nickname) {
        // 检查用户名是否已存在
        LambdaQueryWrapper<User> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(User::getUsername, username);
        if (this.count(wrapper) > 0) {
            throw new RuntimeException("用户名已存在");
        }
        
        User user = new User();
        user.setUsername(username);
        user.setPassword(password);
        user.setNickname(nickname != null ? nickname : username);
        user.setAvatar("glasses");
        user.setRole("普通用户");
        user.setPhone("");
        this.save(user);
        return user;
    }

    public User updateUser(Integer id, Map<String, String> params) {
        User user = this.getById(id);
        if (user == null) {
            throw new RuntimeException("用户不存在");
        }
        
        if (params.containsKey("nickname")) {
            String nickname = params.get("nickname");
            user.setNickname(nickname == null ? null : nickname.trim());
        }
        if (params.containsKey("avatar")) {
            String avatar = params.get("avatar");
            user.setAvatar(avatar == null ? "" : avatar.trim());
        }
        if (params.containsKey("role")) {
            String role = params.get("role");
            user.setRole(role == null || role.isBlank() ? "普通用户" : role.trim());
        }
        if (params.containsKey("phone")) {
            String phone = params.get("phone");
            user.setPhone(phone == null ? "" : phone.trim());
        }
        if (params.containsKey("password")) {
            user.setPassword(params.get("password"));
        }
        
        this.updateById(user);
        return this.getById(id);
    }
}
