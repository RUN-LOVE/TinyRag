package com.tinyrag.db;

import java.time.OffsetDateTime;

public record UploadSession(String id, String workspaceId, String uploaderId, String sha256, String name,
                            long sizeBytes, String documentId, OffsetDateTime expiresAt) {
}
