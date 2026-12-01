package com.projectbrain.crm.api;

import java.util.UUID;

/** Published inside the transaction that deleted a contact or changed its email, so portal access can follow. */
public record ContactChanged(UUID orgId, UUID contactId, boolean deleted, boolean emailChanged) {
}
