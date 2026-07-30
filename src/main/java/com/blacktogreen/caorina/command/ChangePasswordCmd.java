package com.blacktogreen.caorina.command;

public record ChangePasswordCmd(String currentPassword, String newPassword) {}
