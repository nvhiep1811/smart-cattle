import { Alert, Platform } from 'react-native';

/**
 * Asks before something that cannot be taken back. react-native-web's Alert.alert shows nothing and never calls back,
 * so on the web build the browser asks (as signing out does).
 */
export function confirmAction(
  title: string,
  message: string,
  labels: { keep: string; go: string },
  onGo: () => void,
) {
  if (Platform.OS === 'web') {
    if (window.confirm(`${title}\n${message}`)) onGo();
    return;
  }
  Alert.alert(title, message, [
    { text: labels.keep, style: 'cancel' },
    { text: labels.go, style: 'destructive', onPress: onGo },
  ]);
}
