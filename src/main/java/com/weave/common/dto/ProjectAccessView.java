package com.weave.common.dto;
import java.util.UUID;
/** Display-only project permission summary; individual action checks still apply. */
public record ProjectAccessView(UUID projectId, String projectRole, boolean readOnly) {}
