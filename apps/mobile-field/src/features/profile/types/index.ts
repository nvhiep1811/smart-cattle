export interface ProfileShiftStats {
  shiftToday: string;
  shiftType: string;
  daysWorked: string;
  targetPercent: string;
}

export interface ProfileMenuItemConfig {
  key: string;
  label: string;
  value?: string;
  iconName: string;
  onPress: () => void;
}

