const STORAGE_KEY = 'project-brain.pending-portal-invite'

// Session storage keeps the token through sign-in, and it ends with this browser tab.
export function readPendingPortalInvite() {
  try {
    return sessionStorage.getItem(STORAGE_KEY)
  } catch {
    return null
  }
}

export function savePendingPortalInvite(token: string) {
  try {
    sessionStorage.setItem(STORAGE_KEY, token)
  } catch {
    // The invite still works on this page when storage is blocked.
  }
}

export function clearPendingPortalInvite() {
  try {
    sessionStorage.removeItem(STORAGE_KEY)
  } catch {
    // Nothing was stored.
  }
}
