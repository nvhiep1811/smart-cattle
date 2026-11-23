import {
  Camera,
  Check,
  FileText,
  Hash,
  Scale,
  Tag,
  Thermometer,
  Video,
  Soup,
  type LucideIcon,
} from 'lucide-react-native';
import type { EvidenceKind } from '../types';

export const EVIDENCE_ICONS: Record<EvidenceKind, LucideIcon> = {
  cam: Camera,
  vid: Video,
  doc: FileText,
  num: Hash,
  kg: Scale,
  temp: Thermometer,
  tag: Tag,
  ok: Check,
  trough: Soup,
};
