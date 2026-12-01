package com.projectbrain.portal;

import com.projectbrain.crm.api.ContactChanged;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/** A contact's email change cancels its pending invite. Deleting a contact removes its invites and access in the database. */
@Component
class PortalContactListener {

	private final PortalInviteService invites;

	PortalContactListener(PortalInviteService invites) {
		this.invites = invites;
	}

	@EventListener
	void onContactChanged(ContactChanged change) {
		if (change.emailChanged()) {
			invites.onEmailChanged(change.orgId(), change.contactId());
		}
	}

}
