const crypto = require('crypto');
const bcrypt = require('bcryptjs');
const { db } = require('../firebase-config');

class ApiError extends Error {
  constructor(message, code = 400) {
    super(message);
    this.code = code;
  }
}

function fail(msg, code = 400) {
  throw new ApiError(msg, code);
}

function now() {
  return new Date().toISOString().replace('T', ' ').substring(0, 19);
}

function today() {
  return new Date().toISOString().substring(0, 10);
}

/** Get sequential integer IDs for Firestore collections to keep full compatibility */
async function getNextId(name) {
  if (!db) return Math.floor(Date.now() / 1000);
  const ref = db.collection('counters').doc(name);
  return await db.runTransaction(async (tx) => {
    const doc = await tx.get(ref);
    const nextVal = (doc.exists ? (doc.data().value || 0) : 0) + 1;
    tx.set(ref, { value: nextVal }, { merge: true });
    return nextVal;
  });
}

function hashPassword(password) {
  if (!password || password.length < 8 || password.length > 72 || !/[A-Za-z]/.test(password) || !/\d/.test(password)) {
    fail('Password needs 8 to 72 characters with letters and numbers.');
  }
  return bcrypt.hashSync(password, 10);
}

function verifyPassword(password, hash) {
  return bcrypt.compareSync(password, hash);
}

function sha256(str) {
  return crypto.createHash('sha256').update(str).digest('hex');
}

async function createSession(account) {
  const token = crypto.randomBytes(32).toString('hex');
  const tokenHash = sha256(token);
  const sessionMinutes = parseInt(process.env.SESSION_MINUTES || '120', 10);
  const expiresAt = new Date(Date.now() + sessionMinutes * 60 * 1000).toISOString().replace('T', ' ').substring(0, 19);

  if (db) {
    await db.collection('sessions').doc(tokenHash).set({
      token_hash: tokenHash,
      account_id: account.account_id,
      created_at: now(),
      expires_at: expiresAt
    });
  }

  return { token, role: account.role, name: account.full_name };
}

async function verifySession(token) {
  if (!token) fail('Please log in.', 401);
  const tokenHash = sha256(token);
  if (!db) fail('Database connection unavailable.', 500);

  const sessionDoc = await db.collection('sessions').doc(tokenHash).get();
  if (!sessionDoc.exists) fail('Your session expired. Please log in again.', 401);

  const session = sessionDoc.data();
  if (session.expires_at < now()) {
    await db.collection('sessions').doc(tokenHash).delete();
    fail('Your session expired. Please log in again.', 401);
  }

  // Fetch account
  const accountQuery = await db.collection('accounts').where('account_id', '==', session.account_id).limit(1).get();
  if (accountQuery.empty) fail('Please log in.', 401);
  const account = accountQuery.docs[0].data();
  if (!account.active) fail('Account is inactive.', 401);

  if (!account.senior_id && account.role === 'SENIOR') {
    const sQuery = await db.collection('senior_citizens').where('id_number', '==', account.username).limit(1).get();
    if (!sQuery.empty) {
      account.senior_id = sQuery.docs[0].data().senior_id;
    } else {
      const sAll = await db.collection('senior_citizens').get();
      if (!sAll.empty) account.senior_id = sAll.docs[0].data().senior_id;
    }
  }

  // Extend expiration
  const sessionMinutes = parseInt(process.env.SESSION_MINUTES || '120', 10);
  const newExpiresAt = new Date(Date.now() + sessionMinutes * 60 * 1000).toISOString().replace('T', ' ').substring(0, 19);
  await db.collection('sessions').doc(tokenHash).update({ expires_at: newExpiresAt });

  return account;
}

async function logAction(accountId, action, details = '') {
  if (!db) return;
  const log_id = await getNextId('activity_logs');
  await db.collection('activity_logs').doc(String(log_id)).set({
    log_id,
    account_id: accountId,
    action,
    details: details.substring(0, 500),
    created_at: now()
  });
}

async function notify(seniorId, title, message) {
  if (!db) return;
  const notification_id = await getNextId('notifications');
  await db.collection('notifications').doc(String(notification_id)).set({
    notification_id,
    senior_id: seniorId || null,
    title,
    message,
    created_at: now()
  });
}

function item(id, title, subtitle, badge = '', data = {}) {
  const formattedData = {};
  for (const [k, v] of Object.entries(data)) {
    formattedData[k] = v === null || v === undefined ? '' : String(v);
  }
  return {
    id: parseInt(id, 10),
    title: String(title),
    subtitle: String(subtitle),
    badge: String(badge),
    data: formattedData
  };
}

function str(inObj, key, max = 255, required = true) {
  const v = (inObj && inObj[key] !== undefined && inObj[key] !== null ? String(inObj[key]) : '').trim();
  const label = key.replace(/_/g, ' ');
  if (v === '' && required) fail(`Please enter ${label}.`);
  if (v.length > max) fail(`${label.charAt(0).toUpperCase() + label.slice(1)} is too long.`);
  return v;
}

function num(inObj, key, min = 0) {
  const v = inObj ? inObj[key] : '';
  const parsed = parseFloat(v);
  if (isNaN(parsed) || parsed < min || parsed > 99999999) {
    fail(`Invalid ${key.replace(/_/g, ' ')}.`);
  }
  return parsed;
}

function dateval(inObj, key) {
  const v = str(inObj, key, 10);
  if (!/^\d{4}-\d{2}-\d{2}$/.test(v)) fail(`Use YYYY-MM-DD for ${key.replace(/_/g, ' ')}.`);
  return v;
}

function choice(inObj, key, allowed) {
  const v = str(inObj, key, 40);
  if (!allowed.includes(v)) fail(`Invalid ${key.replace(/_/g, ' ')}.`);
  return v;
}

function calculateAge(birthDateStr) {
  if (!birthDateStr) return 0;
  const birthDate = new Date(birthDateStr);
  const todayDate = new Date();
  let age = todayDate.getFullYear() - birthDate.getFullYear();
  const m = todayDate.getMonth() - birthDate.getMonth();
  if (m < 0 || (m === 0 && todayDate.getDate() < birthDate.getDate())) {
    age--;
  }
  return age;
}

module.exports = {
  ApiError,
  fail,
  now,
  today,
  getNextId,
  hashPassword,
  verifyPassword,
  sha256,
  createSession,
  verifySession,
  logAction,
  notify,
  item,
  str,
  num,
  dateval,
  choice,
  calculateAge
};
