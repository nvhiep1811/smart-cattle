import { useRef, useState } from 'react';
import { Linking } from 'react-native';
import { useMutation } from '@tanstack/react-query';
import { router } from 'expo-router';
import { CameraView, useCameraPermissions, type CameraType } from 'expo-camera';
import * as ImagePicker from 'expo-image-picker';
import { useProfile } from '@/features/auth';
import { errorFeedback, successFeedback, tapFeedback } from '@/utils/motion';
import { previewDiagnosis, scanKey } from '@/api/scan.api';
import type { Cow } from '@/api/cattle.api';
import { preparePhoto } from '../utils/prepare';
import type { Shot } from '../types';

/**
 * The scan screen's flow. Opened for a cow (its "Làm việc", or a returned Quét da AI work), that cow is set; else the
 * cow picker asks. A scan worth keeping opens the cow's "Cập nhật thông số" with it, sent to the owner from there.
 */
export function useScanWorkflow(
  keepScan: typeof import('@/features/health').keepScan,
  opened: { cattleId?: string; code?: string; taskId?: string } = {},
) {
  const { farmId } = useProfile();
  const camera = useRef<CameraView>(null);
  const [permission, requestPermission] = useCameraPermissions();
  const [facing, setFacing] = useState<CameraType>('back');
  const [torch, setTorch] = useState(false);
  const given: Cow | null = opened.cattleId
    ? { id: opened.cattleId, code: opened.code ?? '', breed: null, status: 'ACTIVE', barnId: null }
    : null;
  const [cow, setCow] = useState<Cow | null>(given);
  const [picking, setPicking] = useState(!given);
  const [shot, setShot] = useState<Shot | null>(null);
  const [capturing, setCapturing] = useState(false);
  const captureLock = useRef(false);
  // A photo taken or chosen before the cow is known: it goes once the cow is picked.
  const [waiting, setWaiting] = useState<Shot | null>(null);

  const preview = useMutation({
    mutationFn: async ({ cattleId, photo, key }: Shot & { cattleId: string }) =>
      previewDiagnosis(farmId, cattleId, await preparePhoto(photo), key),
    onSuccess: () => successFeedback(),
    onError: () => errorFeedback(),
  });

  /**
   * The scan goes no further on its own: "Cập nhật thông số" opens the cow's full check (temperature, weight, skin,
   * condition) with the scan already in its skin pile; leaving the form sends nothing.
   */
  const toReadings = () => {
    if (!cow || !shot || !preview.data) return;
    keepScan(cow.id, opened.taskId, {
      key: shot.key,
      photo: shot.photo,
      ai: true,
      state: 'done',
      preview: preview.data,
      out: null,
    });
    router.push({
      pathname: '/readings/[id]',
      params: { id: cow.id, code: cow.code, taskId: opened.taskId ?? '' },
    });
  };

  const send = (next: Shot, to: Cow | null = cow) => {
    if (!to) return;
    setShot(next);
    preview.mutate({ ...next, cattleId: to.id });
  };

  /** The photo comes first; without a cow yet, the cow picker asks for it and the photo then goes. */
  const take = (next: Shot) => {
    if (cow) return send(next);
    setWaiting(next);
    setPicking(true);
  };

  const capture = async () => {
    if (captureLock.current) return;
    captureLock.current = true;
    setCapturing(true);
    try {
      tapFeedback();
      const pic = await camera.current?.takePictureAsync({ quality: 0.8 });
      if (pic)
        take({ photo: { uri: pic.uri, width: pic.width, height: pic.height }, key: scanKey() });
    } finally {
      captureLock.current = false;
      setCapturing(false);
    }
  };

  const fromLibrary = async () => {
    const perm = await ImagePicker.requestMediaLibraryPermissionsAsync();
    if (!perm.granted) {
      if (perm.canAskAgain === false) void Linking.openSettings();
      return;
    }
    const res = await ImagePicker.launchImageLibraryAsync({ mediaTypes: ['images'], quality: 0.8 });
    if (res.canceled || !res.assets[0]) return;
    const a = res.assets[0];
    take({
      photo: { uri: a.uri, width: a.width, height: a.height },
      key: scanKey(),
    });
  };

  /** Picks the cow and sends the photo waiting for it; false when none was waiting. */
  const pickCow = (next: Cow) => {
    setCow(next);
    setPicking(false);
    if (!waiting) return false;
    setWaiting(null);
    send(waiting, next);
    return true;
  };

  /** Closing the picker without a cow drops the photo that waited for one. */
  const closePicker = () => {
    setPicking(false);
    setWaiting(null);
  };

  return {
    farmId,
    camera,
    permission,
    requestPermission,
    facing,
    setFacing,
    torch,
    setTorch,
    cow,
    setCow,
    picking,
    setPicking,
    shot,
    setShot,
    capturing,
    waiting,
    preview,
    toReadings,
    send,
    capture,
    fromLibrary,
    pickCow,
    closePicker,
  };
}
