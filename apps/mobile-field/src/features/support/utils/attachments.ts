import { useLingui } from '@lingui/react/macro';
import { useEffect, useRef, useState } from 'react';
import * as Crypto from 'expo-crypto';
import * as ImagePicker from 'expo-image-picker';
import * as DocumentPicker from 'expo-document-picker';
import { File } from 'expo-file-system';
import { Keyboard } from 'react-native';
import {
  MAX_FILES,
  prepareFiles,
  validateFile,
  type PendingFile,
  type UploadApi,
  type UploadTarget,
} from '@smartcattle/support-core';
import {
  createDraft,
  createUpload,
  getAttachment,
  putContent,
  cancelUpload,
} from '@/api/support.api';
import { useProfile } from '@/features/auth';
import { compressPhoto } from '@/utils/compressPhoto';
import { EVIDENCE_PHOTO_PRESET } from '@/utils/photoCompression';

export function useTicketFiles(ticketId?: string) {
  const { t: tr } = useLingui();
  const { farmId } = useProfile();
  const active = useRef(true);
  useEffect(() => {
    active.current = true;
    return () => {
      active.current = false;
    };
  }, []);
  const [target] = useState<UploadTarget>(() =>
    ticketId
      ? { purpose: 'SUPPORT_TICKET_MESSAGE', parentId: ticketId }
      : { key: Crypto.randomUUID() },
  );
  const [files, setFiles] = useState<PendingFile<string>[]>([]);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  const locked = useRef(false);
  const pick = async (source: 'camera' | 'library' | 'pdf') => {
    if (locked.current || files.length >= MAX_FILES) return;
    locked.current = true;
    setBusy(true);
    Keyboard.dismiss();
    setError('');
    try {
      let uri: string, name: string, type: string;
      if (source === 'pdf') {
        const picked = await DocumentPicker.getDocumentAsync({
          type: 'application/pdf',
          copyToCacheDirectory: true,
        });
        if (picked.canceled) return;
        uri = picked.assets[0].uri;
        name = picked.assets[0].name.normalize('NFC');
        type = 'application/pdf';
      } else {
        if (source === 'camera' && !(await ImagePicker.requestCameraPermissionsAsync()).granted) {
          setError(tr`Hãy cấp quyền camera để chụp ảnh.`);
          return;
        }
        const options: ImagePicker.ImagePickerOptions = { mediaTypes: ['images'], quality: 0.8 };
        const picked = await (source === 'camera'
          ? ImagePicker.launchCameraAsync(options)
          : ImagePicker.launchImageLibraryAsync(options));
        if (picked.canceled) return;
        uri = (await compressPhoto(picked.assets[0], EVIDENCE_PHOTO_PRESET)).uri;
        name = 'anh-' + Date.now() + '.jpg';
        type = 'image/jpeg';
      }
      const size = new File(uri).size;
      const file = { name, type, size, source: uri, key: Crypto.randomUUID() };
      if (validateFile(file)) {
        setError(tr`Kiểm tra tên và dung lượng tệp. Ảnh tối đa 5 MB, PDF tối đa 10 MB.`);
        return;
      }
      setFiles((list) => [...list, file]);
    } catch {
      setError(tr`Không chọn được tệp. Vui lòng thử lại.`);
    } finally {
      locked.current = false;
      setBusy(false);
    }
  };
  const prepare = async () => {
    if (locked.current) return null;
    if (!files.length) return {};
    locked.current = true;
    setBusy(true);
    setError('');
    const api: UploadApi<string> = {
      draft: (key) => createDraft(farmId, key),
      intent: (body, key) => createUpload(farmId, body, key),
      put: async (id, f) => {
        // In Expo Go the document picker and File.bytes() use different cache scopes.
        // Read only the local URI returned by the picker or the photo compressor.
        if (!f.source.startsWith('file://')) throw Error('INVALID_URI');
        const bytes = await (await fetch(f.source)).arrayBuffer();
        if (bytes.byteLength !== f.size) throw Error('FILE_CHANGED');
        return putContent(farmId, '/attachments/' + id + '/content', bytes, f.type);
      },
      status: (id) => getAttachment(farmId, '/attachments/' + id),
    };
    try {
      const result = await prepareFiles(files, api, target, () => active.current);
      return active.current ? result : null;
    } catch (e) {
      setError(
        e instanceof Error && e.message === 'REJECTED'
          ? tr`Tệp không qua kiểm tra. Hãy bỏ tệp và chọn lại.`
          : tr`Chưa tải được tệp. Hãy thử lại hoặc bỏ tệp để gửi tin nhắn.`,
      );
      return null;
    } finally {
      locked.current = false;
      setBusy(false);
    }
  };
  const remove = (f: PendingFile<string>) => {
    setFiles((list) => list.filter((x) => x !== f));
    setError('');
    if (f.id) void cancelUpload(farmId, f.id).catch(() => undefined);
  };
  return {
    files,
    busy,
    error,
    pick,
    remove,
    prepare,
    clear: () => {
      setFiles([]);
      setError('');
    },
  };
}
