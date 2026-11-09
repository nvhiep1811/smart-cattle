import type { Photo, VisionResult } from '@/api/scan.api';

export type { Photo, VisionResult };

/** A photo on its way to the model, with the key that makes resending it safe. */
export type Shot = {
  photo: Photo;
  key: string;
};

