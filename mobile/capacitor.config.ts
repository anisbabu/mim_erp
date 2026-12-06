import type { CapacitorConfig } from '@capacitor/cli';

const config: CapacitorConfig = {
  appId: 'com.mimerpbd.app',
  appName: 'MIM ERP',
  webDir: 'www',
  // The app is a thin native shell around the live site: whatever is deployed to
  // mimerpbd.com shows up here immediately, no app-store update needed for content changes.
  server: {
    url: 'https://mimerpbd.com',
    androidScheme: 'https',
  },
  android: {
    allowMixedContent: false,
  },
  plugins: {
    SplashScreen: {
      launchShowDuration: 800,
      backgroundColor: '#1d4f91',
      androidSplashResourceName: 'splash',
      showSpinner: false,
    },
  },
};

export default config;
