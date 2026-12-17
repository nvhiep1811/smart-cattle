import { keepScan } from '@/features/health';
import { ScanScreen } from '@/features/scan';

export default function ScanRoute() {
  return <ScanScreen keepScan={keepScan} />;
}
