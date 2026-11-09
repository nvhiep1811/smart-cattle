/**
 * SmartCattle Mobile Field - CSS & Theme Pre-boot Initialization
 * Ensures NativeWind v4 / react-native-css-interop web runtime has the darkMode flag
 * set to 'class' on :root before styles or mutation observers evaluate.
 */
if (typeof document !== 'undefined' && document.documentElement) {
  document.documentElement.style.setProperty('--css-interop-darkMode', 'class dark');
}

