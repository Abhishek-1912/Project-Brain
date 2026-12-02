package com.projectbrain.organization.api;

public enum Permission {

	VIEW, EDIT_TASKS, MANAGE_PROJECTS, VIEW_AUDIT, EDIT_ORGANIZATION, INVITE_MEMBERS, MANAGE_MEMBERS, MANAGE_JOB_ROLES,
	/** Owner only. */
	SIGN_OFF_RELEASES,
	/** Owner and Admin: leads, clients, contacts, opportunities, follow-ups and portal access. */
	MANAGE_CRM,
	/** Owner and Admin: quotations, proposals, contract drafts, invoices and manual payments. */
	MANAGE_COMMERCIAL,
	/** Owner only: send or withdraw contracts, cancel invoices, void payments, edit billing settings. */
	APPROVE_COMMERCIAL

}
