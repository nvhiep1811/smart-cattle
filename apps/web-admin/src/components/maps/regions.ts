// Bubble positions (percent of the dot-map image) for regions shown on the dashboard maps.
// World map: assets/maps/world-dots.png (1100×520). Vietnam: assets/maps/vn-dots.png (520×1029).
export const WORLD_POSITIONS: Record<string, { x: number; y: number }> = {
  VN: { x: 74.1, y: 52.1 },
  TH: { x: 71.6, y: 50.2 },
  ID: { x: 75.8, y: 61.5 },
  AU: { x: 86.0, y: 72.5 },
  LA: { x: 72.8, y: 48.0 },
  KH: { x: 73.2, y: 53.5 },
};

export const VN_POSITIONS: Record<string, { x: number; y: number }> = {
  HN: { x: 49.4, y: 17.8 },
  SL: { x: 25.6, y: 16.0 },
  NA: { x: 40.2, y: 30.1 },
  GL: { x: 75.6, y: 62.9 },
  DLK: { x: 76.2, y: 71.2 },
  LD: { x: 81.0, y: 76.0 },
  DNA: { x: 64.6, y: 81.4 },
  HCM: { x: 58.9, y: 83.2 },
};
