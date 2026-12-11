package com.chat.auth.dto;

import com.chat.user.MeView;
import java.util.UUID;

public record LoginResponse(MeView user, UUID sessionId) {}
