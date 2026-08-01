package com.blacktogreen.caorina.controller;

public class ConflictException extends RuntimeException {
  public ConflictException(String message) {
    super(message);
  }
}
