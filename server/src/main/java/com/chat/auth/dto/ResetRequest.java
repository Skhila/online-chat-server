package com.chat.auth.dto;

/** Deliberately unvalidated: the endpoint answers 202 for any input (no account enumeration). */
public record ResetRequest(String email) {}
