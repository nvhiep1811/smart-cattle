// Photos that are evidence of a cow (its skin set: the four sides and the AI close-ups) are taken live with the
// camera, never picked from the phone's library, so what the owner reviews is what the worker saw then.

/**
 * Whether the photo library may stand in for the camera: only on the web test build (it has no camera) and only when
 * it is built with EXPO_PUBLIC_TEST_PHOTOS=1. On a phone, never.
 */
export const libraryAllowed = (os: string, flag: string | undefined) =>
  os === 'web' && flag === '1';
