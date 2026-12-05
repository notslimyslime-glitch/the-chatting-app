import type { CapacitorConfig } from '@capacitor/cli';

const config: CapacitorConfig = {
  appId: 'app.chitchat.mobile',
  appName: 'Chit Chat',
  webDir: 'dist',
  server: {
    androidScheme: 'https'
  }
};

export default config;
