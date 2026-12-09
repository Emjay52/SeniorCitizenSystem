const admin = require('firebase-admin');
const path = require('path');
const fs = require('fs');
require('dotenv').config();

const serviceAccountPath = process.env.FIREBASE_SERVICE_ACCOUNT_PATH || path.join(__dirname, 'serviceAccountKey.json');

if (fs.existsSync(serviceAccountPath)) {
  const serviceAccount = require(serviceAccountPath);
  admin.initializeApp({
    credential: admin.credential.cert(serviceAccount)
  });
  console.log('[Firebase] Initialized with Service Account JSON.');
} else {
  // Fallback to default application credentials or mock mode if configured
  try {
    admin.initializeApp();
    console.log('[Firebase] Initialized with default application credentials.');
  } catch (err) {
    console.warn('[Firebase] Warning: Service account file not found at:', serviceAccountPath);
    console.warn('[Firebase] Please place your Firebase serviceAccountKey.json in the backend directory.');
  }
}

const db = admin.apps.length ? admin.firestore() : null;

module.exports = { admin, db };
