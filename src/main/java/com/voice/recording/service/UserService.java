package com.voice.recording.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.voice.recording.entity.User;
import com.voice.recording.mapper.UserMapper;
import org.springframework.stereotype.Service;

import java.util.Map;

@Service
public class UserService extends ServiceImpl<UserMapper, User> {

    public User login(String account, String password) {
        if (account == null || account.isBlank() || password == null) {
            return null;
        }

        String value = account.trim();

        LambdaQueryWrapper<User> phoneWrapper = new LambdaQueryWrapper<>();
        phoneWrapper.eq(User::getPhone, value)
                .eq(User::getPassword, password);
        User phoneUser = this.getOne(phoneWrapper);
        if (phoneUser != null) {
            return phoneUser;
        }

        LambdaQueryWrapper<User> usernameWrapper = new LambdaQueryWrapper<>();
        usernameWrapper.eq(User::getUsername, value)
                .eq(User::getPassword, password);
        return this.getOne(usernameWrapper);
    }

    public User registerByPhone(String phone, String password, String nickname) {
        if (phone == null || phone.isBlank()) {
            throw new RuntimeException("手机号不能为空");
        }
        if (password == null || password.isBlank()) {
            throw new RuntimeException("密码不能为空");
        }

        String trimmedPhone = phone.trim();

        LambdaQueryWrapper<User> phoneWrapper = new LambdaQueryWrapper<>();
        phoneWrapper.eq(User::getPhone, trimmedPhone);
        if (this.count(phoneWrapper) > 0) {
            throw new RuntimeException("手机号已存在");
        }

        User user = new User();
        user.setUsername(trimmedPhone);
        user.setPassword(password);
        user.setNickname(nickname != null && !nickname.isBlank() ? nickname.trim() : trimmedPhone);
        user.setAvatar("glasses");
        user.setRole("普通用户");
        user.setPhone(trimmedPhone);
        this.save(user);
        return this.getById(user.getId());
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
