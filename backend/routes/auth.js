const { db } = require('../firebase-config');
const {
  fail,
  now,
  today,
  getNextId,
  hashPassword,
  verifyPassword,
  sha256,
  createSession,
  str,
  num,
  dateval,
  choice,
  calculateAge,
  logAction
} = require('../lib/db');

async function findAccount(login) {
  if (!db) return null;
  const cleanLogin = String(login || '').trim();

  // 1. Check senior_citizens by id_number first
  const sQuery = await db.collection('senior_citizens').where('id_number', '==', cleanLogin).limit(1).get();
  if (!sQuery.empty) {
    const senior = sQuery.docs[0].data();
    const accQuery = await db.collection('accounts').where('senior_id', '==', senior.senior_id).limit(1).get();
    if (!accQuery.empty) {
      const acc = accQuery.docs[0].data();
      return { ...acc, account_status: senior.account_status };
    }
  }

  // 2. Check accounts by username
  const uQuery = await db.collection('accounts').where('username', '==', cleanLogin).limit(1).get();
  if (!uQuery.empty) {
    const acc = uQuery.docs[0].data();
    let seniorStatus = acc.account_status;
    if (acc.senior_id) {
      const sDoc = await db.collection('senior_citizens').doc(String(acc.senior_id)).get();
      if (sDoc.exists) seniorStatus = sDoc.data().account_status;
    }
    return { ...acc, account_status: seniorStatus };
  }

  // 3. Check accounts by email
  const eQuery = await db.collection('accounts').where('email', '==', cleanLogin).limit(1).get();
  if (!eQuery.empty) {
    const acc = eQuery.docs[0].data();
    let seniorStatus = acc.account_status;
    if (acc.senior_id) {
      const sDoc = await db.collection('senior_citizens').doc(String(acc.senior_id)).get();
      if (sDoc.exists) seniorStatus = sDoc.data().account_status;
    }
    return { ...acc, account_status: seniorStatus };
  }

  return null;
}

function validateSeniorFields(inObj) {
  const f = {
    id_type: str(inObj, 'id_type', 60, false) || 'OSCA Senior ID',
    id_number: str(inObj, 'id_number', 40),
    first_name: str(inObj, 'first_name', 60),
    middle_name: str(inObj, 'middle_name', 60, false),
    last_name: str(inObj, 'last_name', 60),
    birth_date: dateval(inObj, 'birth_date'),
    gender: choice(inObj, 'gender', ['Male', 'Female']),
    address: str(inObj, 'address'),
    barangay: str(inObj, 'barangay', 80),
    contact_number: str(inObj, 'contact_number', 20),
    email: str(inObj, 'email', 120, false) || null
  };

  const age = calculateAge(f.birth_date);
  if (age < 60 || f.birth_date > today()) {
    fail('The person must be at least 60 years old.');
  }
  if (!/^[0-9+\- ]{7,20}$/.test(f.contact_number)) {
    fail('Invalid contact number.');
  }
  if (f.email && !/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(f.email)) {
    fail('Invalid email address.');
  }
  return f;
}

async function createSenior(inObj, status) {
  if (!db) fail('Database connection unavailable.', 500);
  const f = validateSeniorFields(inObj);
  const passwordHash = hashPassword(inObj.password);

  // Check unique ID number
  const existingId = await db.collection('senior_citizens').where('id_number', '==', f.id_number).limit(1).get();
  if (!existingId.empty) fail('That Senior Citizen ID is already registered.', 409);

  const senior_id = await getNextId('senior_citizens');
  const account_id = await getNextId('accounts');

  const seniorData = {
    ...f,
    senior_id,
    registration_date: today(),
    account_status: status,
    verified_at: status === 'ACTIVE' ? now() : null,
    photo: null
  };

  const accountData = {
    account_id,
    role: 'SENIOR',
    username: f.id_number,
    email: f.email,
    full_name: `${f.first_name} ${f.last_name}`,
    password_hash: passwordHash,
    senior_id,
    active: status === 'ACTIVE' ? 1 : 0,
    failed_logins: 0,
    locked_until: null,
    reset_hash: null,
    reset_expires: null,
    reset_tries: 0
  };

  await db.collection('senior_citizens').doc(String(senior_id)).set(seniorData);
  await db.collection('accounts').doc(String(account_id)).set(accountData);

  return senior_id;
}

async function p_login(inObj) {
  const username = str(inObj, 'username', 120);
  const password = String(inObj.password || '');

  let account = await findAccount(username);
  if (!account && db) {
    const sCheck = await db.collection('senior_citizens').where('id_number', '==', username).where('account_status', '==', 'PENDING').limit(1).get();
    if (!sCheck.empty) {
      fail('Your registration is pending administrator confirmation. Please wait for confirmation.', 401);
    }
  }

  if (!account) {
    fail('Account not found.', 401);
  }

  const seniorStatus = account.account_status || (account.role === 'ADMIN' ? 'ACTIVE' : 'PENDING');
  if (seniorStatus === 'PENDING') {
    fail('Your registration is pending administrator confirmation. Please wait for confirmation.', 401);
  }
  if (seniorStatus === 'ARCHIVED') {
    fail('Account archived.', 401);
  }
  if (account.active === 0 || seniorStatus === 'INACTIVE' || seniorStatus === 'DEACTIVATED') {
    fail('Account deactivated.', 401);
  }

  if (account.locked_until && account.locked_until > now()) {
    fail('Too many attempts. Try again in 15 minutes.', 429);
  }

  if (!verifyPassword(password, account.password_hash)) {
    if (db) {
      const n = (account.failed_logins || 0) + 1;
      const lockedUntil = n >= 5 ? new Date(Date.now() + 15 * 60 * 1000).toISOString().replace('T', ' ').substring(0, 19) : null;
      await db.collection('accounts').doc(String(account.account_id)).update({
        failed_logins: n >= 5 ? 0 : n,
        locked_until: lockedUntil
      });
    }
    fail('Incorrect username or password.', 401);
  }

  if (db) {
    await db.collection('accounts').doc(String(account.account_id)).update({
      failed_logins: 0,
      locked_until: null
    });
  }

  if (account.role === 'ADMIN') {
    await logAction(account.account_id, 'LOGIN');
  }

  return await createSession(account);
}

async function p_register(inObj) {
  await createSenior(inObj, 'PENDING');
  return null;
}

async function p_forgot(inObj) {
  const username = str(inObj, 'username', 120);
  const account = await findAccount(username);
  if (account && account.email && account.active && db) {
    const code = String(Math.floor(100000 + Math.random() * 900000));
    const resetExpires = new Date(Date.now() + 15 * 60 * 1000).toISOString().replace('T', ' ').substring(0, 19);
    await db.collection('accounts').doc(String(account.account_id)).update({
      reset_hash: sha256(code),
      reset_expires: resetExpires,
      reset_tries: 0
    });
  }
  return null;
}

async function p_reset(inObj) {
  const username = str(inObj, 'username', 120);
  const code = str(inObj, 'code', 6);
  const newPassword = inObj.new_password;

  const account = await findAccount(username);
  const bad = 'Invalid or expired code.';

  if (!account || !account.reset_hash || account.reset_expires < now() || (account.reset_tries || 0) >= 5) {
    fail(bad);
  }

  if (account.reset_hash !== sha256(code)) {
    if (db) {
      await db.collection('accounts').doc(String(account.account_id)).update({
        reset_tries: (account.reset_tries || 0) + 1
      });
    }
    fail(bad);
  }

  const passwordHash = hashPassword(newPassword);
  if (db) {
    await db.collection('accounts').doc(String(account.account_id)).update({
      password_hash: passwordHash,
      reset_hash: null,
      reset_expires: null,
      failed_logins: 0,
      locked_until: null
    });

    // Invalidate sessions
    const sessions = await db.collection('sessions').where('account_id', '==', account.account_id).get();
    const batch = db.batch();
    sessions.forEach((doc) => batch.delete(doc.ref));
    await batch.commit();
  }

  return null;
}

module.exports = {
  p_login,
  p_register,
  p_forgot,
  p_reset,
  validateSeniorFields,
  createSenior
};
