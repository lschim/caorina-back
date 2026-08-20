package com.blacktogreen.caorina.command;

public record ResetPasswordCmd(String token, String newPassword) {}
