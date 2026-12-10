package com.chat.auth.dto;

import com.chat.user.UserView;
import java.util.UUID;

public record LoginResponse(UserView user, UUID sessionId) {}
