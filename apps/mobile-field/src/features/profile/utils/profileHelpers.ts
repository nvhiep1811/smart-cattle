export function calculateInitials(name?: string | null): string {
  if (!name) return 'NV';
  const parts = name.trim().split(/\s+/);
  if (parts.length >= 2) {
    return (parts[0][0] + parts[parts.length - 1][0]).toUpperCase();
  }
  return (name.slice(0, 2) || 'NV').toUpperCase();
}

export function formatWorkerRole(username: string): string {
  return `@${username} · Nhân viên hiện trường`;
}

