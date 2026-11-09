/** Local sunrise and sunset, in minutes from midnight. */
export interface SunTimes {
  sunrise: number;
  sunset: number;
}

/** The old fixed day, still used when nothing better is known. */
export const DEFAULT_SUN: SunTimes = { sunrise: 360, sunset: 1080 };

// Administrative centres of the 34 provinces (codes as in backend V52), [latitude, longitude].
const PROVINCE_CENTRE: Record<string, [number, number]> = {
  '01': [21.03, 105.85],
  '04': [22.67, 106.26],
  '08': [21.82, 105.21],
  '11': [21.39, 103.02],
  '12': [22.4, 103.46],
  '14': [21.33, 103.91],
  '15': [21.72, 104.9],
  '19': [21.59, 105.85],
  '20': [21.85, 106.76],
  '22': [20.95, 107.08],
  '24': [21.27, 106.19],
  '25': [21.32, 105.4],
  '31': [20.86, 106.68],
  '33': [20.65, 106.05],
  '37': [20.25, 105.97],
  '38': [19.81, 105.78],
  '40': [18.68, 105.68],
  '42': [18.34, 105.91],
  '44': [17.47, 106.62],
  '46': [16.46, 107.59],
  '48': [16.05, 108.2],
  '51': [15.12, 108.8],
  '52': [13.78, 109.22],
  '56': [12.24, 109.19],
  '66': [12.67, 108.04],
  '68': [11.94, 108.44],
  '75': [10.95, 106.82],
  '79': [10.78, 106.7],
  '80': [10.54, 106.41],
  '82': [10.36, 106.36],
  '86': [10.25, 105.97],
  '91': [10.01, 105.08],
  '92': [10.03, 105.78],
  '96': [9.18, 105.15],
};

// A farm without a province: the middle of Vietnam, within ~20 minutes of every province.
const VIETNAM_CENTRE: [number, number] = [16.0, 107.5];

export function provinceCentre(provinceCode?: string | null): [number, number] {
  return (provinceCode && PROVINCE_CENTRE[provinceCode]) || VIETNAM_CENTRE;
}

const rad = (deg: number) => (deg * Math.PI) / 180;

/**
 * NOAA sunrise/sunset for the local calendar day of `date` (about a minute off at these latitudes),
 * converted to the device's local time. Falls back to the fixed day where the sun does not rise or set.
 */
export function sunTimes(date: Date, latitude: number, longitude: number): SunTimes {
  const start = new Date(date.getFullYear(), 0, 1);
  const dayOfYear = Math.floor((date.getTime() - start.getTime()) / 86_400_000) + 1;
  const g = ((2 * Math.PI) / 365) * (dayOfYear - 1);
  const eqTime =
    229.18 *
    (0.000075 +
      0.001868 * Math.cos(g) -
      0.032077 * Math.sin(g) -
      0.014615 * Math.cos(2 * g) -
      0.040849 * Math.sin(2 * g));
  const decl =
    0.006918 -
    0.399912 * Math.cos(g) +
    0.070257 * Math.sin(g) -
    0.006758 * Math.cos(2 * g) +
    0.000907 * Math.sin(2 * g) -
    0.002697 * Math.cos(3 * g) +
    0.00148 * Math.sin(3 * g);
  const lat = rad(latitude);
  // 90.833°: the sun's upper limb on the horizon, with atmospheric refraction.
  const cosHa =
    Math.cos(rad(90.833)) / (Math.cos(lat) * Math.cos(decl)) - Math.tan(lat) * Math.tan(decl);
  if (cosHa < -1 || cosHa > 1) return DEFAULT_SUN;
  const ha = (Math.acos(cosHa) * 180) / Math.PI;
  const utcOffset = -date.getTimezoneOffset();
  const local = (utcMinutes: number) =>
    Math.round((((utcMinutes + utcOffset) % 1440) + 1440) % 1440);
  return {
    sunrise: local(720 - 4 * (longitude + ha) - eqTime),
    sunset: local(720 - 4 * (longitude - ha) - eqTime),
  };
}

/**
 * Maps a clock minute onto the fixed 06:00/18:00 day the sky palette was drawn for, so dawn, golden
 * hour and dusk follow the real sunrise and sunset instead of the clock.
 */
export function toSolarMinutes(minute: number, sun: SunTimes): number {
  const { sunrise, sunset } = sun;
  if (minute < sunrise) return (minute * DEFAULT_SUN.sunrise) / sunrise;
  if (minute < sunset) {
    return (
      DEFAULT_SUN.sunrise +
      ((minute - sunrise) * (DEFAULT_SUN.sunset - DEFAULT_SUN.sunrise)) / (sunset - sunrise)
    );
  }
  return DEFAULT_SUN.sunset + ((minute - sunset) * (1440 - DEFAULT_SUN.sunset)) / (1440 - sunset);
}
