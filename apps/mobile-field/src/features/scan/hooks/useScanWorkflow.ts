import { useRef, useState } from 'react';
import { useMutation } from '@tanstack/react-query';
import { CameraView, useCameraPermissions, type CameraType } from 'expo-camera';
import * as ImagePicker from 'expo-image-picker';
import { useProfile } from '@/features/auth';
import { errorFeedback, successFeedback, tapFeedback } from '@/utils/motion';
import { previewDiagnosis, saveDiagnosis, scanKey } from '@/api/scan.api';
import type { Cow } from '@/api/cattle.api';
import { preparePhoto } from '../utils/prepare';
import type { Shot } from '../types';

export function useScanWorkflow() {
  const { farmId } = useProfile();
  const camera = useRef<CameraView>(null);
  const [permission, requestPermission] = useCameraPermissions();
  const [facing, setFacing] = useState<CameraType>('back');
  const [torch, setTorch] = useState(false);
  const [cow, setCow] = useState<Cow | null>(null);
  const [picking, setPicking] = useState(true);
  const [shot, setShot] = useState<Shot | null>(null);

  const preview = useMutation({
    mutationFn: async ({ cattleId, photo, key }: Shot & { cattleId: string }) =>
      previewDiagnosis(farmId, cattleId, await preparePhoto(photo), key),
    onSuccess: () => successFeedback(),
    onError: () => errorFeedback(),
  });

  const save = useMutation({
    mutationFn: (previewId: string) => saveDiagnosis(farmId, previewId),
    onSuccess: () => successFeedback(),
    onError: () => errorFeedback(),
  });

  const send = (next: Shot) => {
    if (!cow) return;
    setShot(next);
    save.reset();
    preview.mutate({ ...next, cattleId: cow.id });
  };

  const capture = async () => {
    if (!cow) return setPicking(true);
    tapFeedback();
    const pic = await camera.current?.takePictureAsync({ quality: 0.9 });
    if (pic)
      send({ photo: { uri: pic.uri, width: pic.width, height: pic.height }, key: scanKey() });
  };

  const fromLibrary = async () => {
    if (!cow) return setPicking(true);
    const res = await ImagePicker.launchImageLibraryAsync({ mediaTypes: ['images'], quality: 1 });
    if (res.canceled || !res.assets[0]) return;
    const a = res.assets[0];
    send({
      photo: { uri: a.uri, width: a.width, height: a.height },
      key: scanKey(),
    });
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
    preview,
    save,
    send,
    capture,
    fromLibrary,
  };
}
