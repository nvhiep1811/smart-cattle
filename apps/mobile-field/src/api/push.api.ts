import { api } from './client';
import type { Device } from '@/lib/pushInstallation';

// Push installations and tapped-push navigation (contract: docs/api/openapi-notification-delivery-v1.yaml). The
// secret and the token are never logged.

export interface Registered {
  id: string;
  generation: number;
  installationSecret: string;
}

export interface Installation {
  id: string;
  generation: number;
  state: 'ACTIVE' | 'REVOKED' | 'DISABLED';
}

export interface Destination {
  eventId: string;
  farmId: string;
  destination: string;
  resourceId: string;
  inboxNotificationId?: string | null;
}

/** PUT: register, refresh or rebind this phone; each success rotates the secret once. */
export const registerInstallation = (
  id: string,
  body: Device & { expectedGeneration: number; installationSecret?: string },
) => api<Registered>(`/notification-installations/${id}`, { method: 'PUT', body });

export const readInstallation = (id: string) =>
  api<Installation>(`/notification-installations/${id}`);

/** A lost registration response: the account that owns the phone gets a new secret. */
export const rotateInstallationSecret = (id: string, expectedGeneration: number) =>
  api<Registered>(`/notification-installations/${id}/secret-rotations`, {
    method: 'POST',
    body: { expectedGeneration },
  });

export const revokeInstallation = (
  id: string,
  body: { expectedGeneration: number; installationSecret: string },
) => api<Installation>(`/notification-installations/${id}`, { method: 'DELETE', body });

/** Where a tapped push leads (data.eventId of the push); 404 when it no longer belongs to this person. */
export const eventDestination = (eventId: string) =>
  api<Destination>(`/notifications/events/${eventId}/destination`);
