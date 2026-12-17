export async function readEvidenceBytes(
  uri: string,
  readLocal?: (path: string) => Promise<ArrayBuffer | null>,
) {
  // Expo Go's Android fetch can return a text 404 for a valid scoped file URI.
  if (readLocal && uri.startsWith('file://')) return readLocal(uri);
  const response = await fetch(uri);
  return response.ok ? response.arrayBuffer() : null;
}
