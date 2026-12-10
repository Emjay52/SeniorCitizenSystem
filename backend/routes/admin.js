const { db } = require('../firebase-config');
const {
  fail,
  now,
  today,
  getNextId,
  hashPassword,
  logAction,
  notify,
  item,
  str,
  num,
  dateval,
  choice,
  calculateAge
} = require('../lib/db');
const { validateSeniorFields, createSenior } = require('./auth');

function money(v) {
  return 'PHP ' + Number(v || 0).toLocaleString('en-US', { minimumFractionDigits: 2, maximumFractionDigits: 2 });
}

async function a_dashboard(inObj, who) {
  if (!db) fail('Database unavailable.', 500);

  const seniorsSnap = await db.collection('senior_citizens').get();
  const seniors = seniorsSnap.docs.map(d => d.data());
  const activeSeniors = seniors.filter(s => s.account_status !== 'ARCHIVED');

  const appsSnap = await db.collection('applications').get();
  const apps = appsSnap.docs.map(d => d.data());

  const txsSnap = await db.collection('transactions').get();
  const txs = txsSnap.docs.map(d => d.data());

  const programsSnap = await db.collection('programs').get();
  const programsCount = programsSnap.size;

  const approvedSeniorIds = new Set(apps.filter(a => ['APPROVED', 'RELEASED'].includes(a.status)).map(a => a.senior_id));
  const pendingCount = apps.filter(a => ['PENDING', 'UNDER_VERIFICATION'].includes(a.status)).length;
  const rejectedCount = apps.filter(a => a.status === 'REJECTED').length;

  const totalDistributed = txs.filter(t => t.status === 'RELEASED' && (parseFloat(t.amount) || 0) > 0).reduce((acc, t) => acc + (parseFloat(t.amount) || 0), 0);

  const cards = [
    { label: 'Registered senior citizens', value: String(activeSeniors.length) },
    { label: 'Approved beneficiaries', value: String(approvedSeniorIds.size) },
    { label: 'Pending applications', value: String(pendingCount) },
    { label: 'Rejected applications', value: String(rejectedCount) },
    { label: 'Total assistance distributed', value: money(totalDistributed) },
    { label: 'Active beneficiaries', value: String(approvedSeniorIds.size) },
    { label: 'Assistance programs', value: String(programsCount) }
  ];

  // Applications by status
  const statusCounts = {};
  apps.forEach(a => {
    statusCounts[a.status] = (statusCounts[a.status] || 0) + 1;
  });
  const appStatusPoints = Object.keys(statusCounts).map(st => ({ label: st, value: statusCounts[st] }));

  // Seniors by barangay
  const barangayCounts = {};
  activeSeniors.forEach(s => {
    if (s.barangay) {
      barangayCounts[s.barangay] = (barangayCounts[s.barangay] || 0) + 1;
    }
  });
  const barangayPoints = Object.keys(barangayCounts)
    .map(b => ({ label: b, value: barangayCounts[b] }))
    .sort((a, b) => b.value - a.value)
    .slice(0, 10);

  const recentSeniors = await a_seniors({ search: '' }, who);
  const recentTxs = await a_transactions({ search: '' }, who);

  return {
    cards,
    charts: [
      { title: 'Applications by status', points: appStatusPoints },
      { title: 'Senior citizens by barangay', points: barangayPoints }
    ],
    sections: [
      { title: 'Recent registrations', items: recentSeniors.slice(0, 5) },
      { title: 'Recent transactions', items: recentTxs.slice(0, 5) }
    ]
  };
}

/* ---------- Senior Citizens ---------- */
async function a_seniors(inObj, who) {
  if (!db) return [];
  const search = (inObj.search || '').toLowerCase().trim();
  const barangayFilter = inObj.barangay || '';
  const isArchived = Boolean(inObj.archived);

  const snap = await db.collection('senior_citizens').get();
  let list = snap.docs.map(d => d.data());

  list = list.filter(s => {
    if (isArchived ? s.account_status !== 'ARCHIVED' : s.account_status === 'ARCHIVED') return false;
    if (barangayFilter && s.barangay !== barangayFilter) return false;
    if (search) {
      const fullName = `${s.first_name} ${s.last_name}`.toLowerCase();
      const idNum = (s.id_number || '').toLowerCase();
      return fullName.includes(search) || idNum.includes(search);
    }
    return true;
  });

  list.sort((a, b) => `${a.last_name}, ${a.first_name}`.localeCompare(`${b.last_name}, ${b.first_name}`));

  return list.map(x => {
    const age = calculateAge(x.birth_date);
    const dataObj = { ...x, age: String(age) };
    return item(
      x.senior_id,
      `${x.last_name}, ${x.first_name} ${x.middle_name || ''}`,
      `ID ${x.id_number} | Age ${age} | ${x.barangay}`,
      x.account_status,
      dataObj
    );
  });
}

async function a_senior_add(inObj, who) {
  const id = await createSenior(inObj, 'ACTIVE');
  await logAction(who.account_id, 'ADD_SENIOR', `senior ${id}`);
  return 'Senior citizen registered.';
}

async function a_senior_edit(inObj, who) {
  const id = parseInt(num(inObj, 'id', 1), 10);
  const docRef = db.collection('senior_citizens').doc(String(id));
  const doc = await docRef.get();
  if (!doc.exists) fail('Record not found.', 404);

  const f = validateSeniorFields(inObj);
  await docRef.update(f);

  // Update account
  const accountQuery = await db.collection('accounts').where('senior_id', '==', id).limit(1).get();
  if (!accountQuery.empty) {
    await accountQuery.docs[0].ref.update({
      username: f.id_number,
      email: f.email,
      full_name: `${f.first_name} ${f.last_name}`
    });
  }

  await logAction(who.account_id, 'EDIT_SENIOR', `senior ${id}`);
  return 'Record updated.';
}

async function setSeniorStatus(inObj, who, status, active) {
  const id = parseInt(num(inObj, 'id', 1), 10);
  const docRef = db.collection('senior_citizens').doc(String(id));
  const doc = await docRef.get();
  if (!doc.exists) fail('Record not found.', 404);

  const current = doc.data();
  const updateData = {
    account_status: status,
    verified_at: status === 'ACTIVE' ? (current.verified_at || now()) : current.verified_at
  };
  await docRef.update(updateData);

  const accountQuery = await db.collection('accounts').where('senior_id', '==', id).limit(1).get();
  if (!accountQuery.empty) {
    await accountQuery.docs[0].ref.update({ active });
  }

  await logAction(who.account_id, `SENIOR_${status}`, `senior ${id}`);
  return `Status set to ${status}.`;
}

async function a_senior_verify(inObj, who) { return await setSeniorStatus(inObj, who, 'ACTIVE', 1); }
async function a_senior_deactivate(inObj, who) { return await setSeniorStatus(inObj, who, 'INACTIVE', 0); }
async function a_senior_archive(inObj, who) { return await setSeniorStatus(inObj, who, 'ARCHIVED', 0); }

async function a_senior_reset_password(inObj, who) {
  const id = parseInt(num(inObj, 'id', 1), 10);
  const passwordHash = hashPassword(inObj.new_password);

  const accountQuery = await db.collection('accounts').where('senior_id', '==', id).limit(1).get();
  if (!accountQuery.empty) {
    const acc = accountQuery.docs[0];
    await acc.ref.update({
      password_hash: passwordHash,
      failed_logins: 0,
      locked_until: null
    });

    const sessions = await db.collection('sessions').where('account_id', '==', acc.data().account_id).get();
    const batch = db.batch();
    sessions.forEach(d => batch.delete(d.ref));
    await batch.commit();
  }

  await logAction(who.account_id, 'RESET_SENIOR_PASSWORD', `senior ${id}`);
  return 'Password reset.';
}

async function a_senior_photo(inObj, who) {
  const id = parseInt(num(inObj, 'id', 1), 10);
  const photo = String(inObj.photo || '');
  await db.collection('senior_citizens').doc(String(id)).update({ photo });
  await logAction(who.account_id, 'SENIOR_PHOTO', `senior ${id}`);
  return 'Photo saved.';
}

async function a_senior_delete(inObj, who) {
  const id = parseInt(num(inObj, 'id', 1), 10);
  if (!db) fail('Database unavailable.', 500);
  const docRef = db.collection('senior_citizens').doc(String(id));
  const doc = await docRef.get();
  if (!doc.exists) fail('Record not found.', 404);

  const batch = db.batch();
  batch.delete(docRef);

  const accQuery = await db.collection('accounts').where('senior_id', '==', id).get();
  for (const accDoc of accQuery.docs) {
    const sessQuery = await db.collection('sessions').where('account_id', '==', accDoc.data().account_id).get();
    sessQuery.forEach(s => batch.delete(s.ref));
    batch.delete(accDoc.ref);
  }

  const appsQuery = await db.collection('applications').where('senior_id', '==', id).get();
  for (const appDoc of appsQuery.docs) {
    const histQuery = await db.collection('application_history').where('application_id', '==', appDoc.data().application_id).get();
    histQuery.forEach(h => batch.delete(h.ref));
    batch.delete(appDoc.ref);
  }

  const txQuery = await db.collection('transactions').where('senior_id', '==', id).get();
  txQuery.forEach(d => batch.delete(d.ref));

  const drQuery = await db.collection('discount_records').where('senior_id', '==', id).get();
  drQuery.forEach(d => batch.delete(d.ref));

  await batch.commit();

  await logAction(who.account_id, 'DELETE_SENIOR', `senior ${id}`);
  return 'Senior citizen removed permanently.';
}

async function a_senior_restore(inObj, who) {
  const id = parseInt(num(inObj, 'id', 1), 10);
  if (!db) fail('Database unavailable.', 500);
  const docRef = db.collection('senior_citizens').doc(String(id));
  const doc = await docRef.get();
  if (!doc.exists) fail('Record not found.', 404);

  await docRef.update({ account_status: 'INACTIVE' });
  const accQuery = await db.collection('accounts').where('senior_id', '==', id).limit(1).get();
  if (!accQuery.empty) {
    await accQuery.docs[0].ref.update({ active: 1 });
  }

  await logAction(who.account_id, 'RESTORE_SENIOR', `senior ${id}`);
  return 'Senior citizen restored and moved back to Senior Citizen Management.';
}

/* ---------- Applications ---------- */
async function a_applications(inObj, who) {
  if (!db) return [];
  const search = (inObj.search || '').toLowerCase().trim();
  const statusFilter = inObj.status || '';

  const appsSnap = await db.collection('applications').get();
  const seniorsSnap = await db.collection('senior_citizens').get();
  const programsSnap = await db.collection('programs').get();

  const seniorsMap = new Map(seniorsSnap.docs.map(d => [d.data().senior_id, d.data()]));
  const programsMap = new Map(programsSnap.docs.map(d => [d.data().program_id, d.data()]));

  const isArchived = Boolean(inObj.archived);

  let list = appsSnap.docs.map(d => d.data());

  list = list.filter(a => {
    if (isArchived ? a.status !== 'ARCHIVED' : a.status === 'ARCHIVED') return false;
    if (!statusFilter && a.status === 'RELEASED') return false;
    if (statusFilter && a.status !== statusFilter) return false;
    const s = seniorsMap.get(a.senior_id) || {};
    const p = programsMap.get(a.program_id) || {};
    const benName = `${s.first_name || ''} ${s.last_name || ''}`.toLowerCase();
    const progName = (p.name || '').toLowerCase();
    if (search && !benName.includes(search) && !progName.includes(search)) return false;
    return true;
  });

  list.sort((a, b) => b.application_id - a.application_id);

  return list.map(a => {
    const s = seniorsMap.get(a.senior_id) || {};
    const p = programsMap.get(a.program_id) || {};
    const beneficiary = `${s.last_name || ''}, ${s.first_name || ''}`;
    const fullData = {
      ...a,
      beneficiary,
      id_type: s.id_type || 'OSCA Senior ID',
      id_number: s.id_number || '',
      barangay: s.barangay || '',
      age: String(calculateAge(s.birth_date)),
      program: p.name || '',
      min_age: String(p.min_age || 60),
      requirements: p.requirements || '',
      amount: String(p.amount || 0)
    };

    return item(
      a.application_id,
      beneficiary,
      `${p.name || 'Program'}\nApplied ${a.applied_at}`,
      a.status,
      fullData
    );
  });
}

async function a_application_delete(inObj, who) {
  if (!db) fail('Database unavailable.', 500);
  const id = parseInt(num(inObj, 'id', 1), 10);
  const snap = await db.collection('application_history').where('application_id', '==', id).get();
  const batch = db.batch();
  snap.docs.forEach(d => batch.delete(d.ref));
  batch.delete(db.collection('applications').doc(String(id)));
  await batch.commit();
  await logAction(who.account_id, 'DELETE_APPLICATION', `application ${id}`);
  return 'Application deleted permanently.';
}

async function applyProgramInternal(who, seniorId, programId, remarks = 'Application submitted') {
  const seniorDoc = await db.collection('senior_citizens').doc(String(seniorId)).get();
  if (!seniorDoc.exists) fail('Senior citizen not found.', 404);
  const s = seniorDoc.data();
  if (s.account_status !== 'ACTIVE') fail('Your account must be verified by an administrator before applying for assistance.');

  const progDoc = await db.collection('programs').doc(String(programId)).get();
  if (!progDoc.exists) fail('Program not found.', 404);
  const p = progDoc.data();
  if (p.status !== 'OPEN' || today() < p.start_date || today() > p.end_date) {
    fail('This program is not accepting applications.');
  }

  const age = calculateAge(s.birth_date);
  if (age < p.min_age) fail(`Not eligible: minimum age is ${p.min_age}.`);

  // Check in-progress applications
  const existingApp = await db.collection('applications')
    .where('senior_id', '==', seniorId)
    .where('program_id', '==', programId)
    .get();

  const activeApp = existingApp.docs.map(d => d.data())
    .find(a => ['PENDING', 'UNDER_VERIFICATION'].includes(a.status));

  if (activeApp) fail('You already have an active application under review for this program.', 409);

  const cancelledAppDoc = existingApp.docs
    .find(d => ['CANCELLED', 'REJECTED'].includes(d.data().status));

  if (cancelledAppDoc) {
    const appId = cancelledAppDoc.data().application_id;
    await cancelledAppDoc.ref.update({ status: 'PENDING', remarks, updated_at: now() });
    const history_id = await getNextId('application_history');
    await db.collection('application_history').doc(String(history_id)).set({
      history_id,
      application_id: appId,
      status: 'PENDING',
      remarks,
      account_id: who.account_id,
      created_at: now()
    });
    return appId;
  }

  const application_id = await getNextId('applications');
  const appData = {
    application_id,
    senior_id: seniorId,
    program_id: programId,
    status: 'PENDING',
    remarks: remarks,
    applied_at: now(),
    updated_at: now()
  };

  await db.collection('applications').doc(String(application_id)).set(appData);

  const history_id = await getNextId('application_history');
  await db.collection('application_history').doc(String(history_id)).set({
    history_id,
    application_id,
    status: 'PENDING',
    remarks: remarks,
    account_id: who.account_id,
    created_at: now()
  });

  return application_id;
}

async function a_application_add(inObj, who) {
  const id = await applyProgramInternal(who, parseInt(num(inObj, 'senior_id', 1), 10), parseInt(num(inObj, 'program_id', 1), 10));
  await logAction(who.account_id, 'ADD_APPLICATION', `application ${id}`);
  return 'Application created.';
}

async function a_application_history(inObj, who) {
  const id = parseInt(num(inObj, 'id', 1), 10);
  const snap = await db.collection('application_history').where('application_id', '==', id).get();
  const accountsSnap = await db.collection('accounts').get();
  const accountsMap = new Map(accountsSnap.docs.map(d => [d.data().account_id, d.data().full_name]));

  const list = snap.docs.map(d => d.data());
  list.sort((a, b) => a.history_id - b.history_id);

  return list.map(x => item(
    x.history_id,
    x.status,
    `${x.remarks || ''}\n${accountsMap.get(x.account_id) || 'Admin'} | ${x.created_at}`,
    '',
    x
  ));
}

async function setAppStatus(inObj, who, status, fromAllowed, needRemarks) {
  const id = parseInt(num(inObj, 'id', 1), 10);
  const remarks = str(inObj, 'remarks', 500, needRemarks);

  const appRef = db.collection('applications').doc(String(id));
  const appDoc = await appRef.get();
  if (!appDoc.exists) fail('Application not found.', 404);

  const a = appDoc.data();
  if (!fromAllowed.includes(a.status)) fail(`Not allowed while the application is ${a.status}.`, 409);

  await appRef.update({
    status,
    remarks,
    updated_at: now()
  });

  const history_id = await getNextId('application_history');
  await db.collection('application_history').doc(String(history_id)).set({
    history_id,
    application_id: id,
    status,
    remarks,
    account_id: who.account_id,
    created_at: now()
  });

  const statusTitle = status.toLowerCase().replace(/_/g, ' ');
  await notify(
    a.senior_id,
    `Application ${statusTitle}`,
    `Your application #${id} is now ${statusTitle}${remarks ? `. Remarks: ${remarks}` : '.'}`
  );

  await logAction(who.account_id, `APPLICATION_${status}`, `application ${id}`);
  return 'Application updated.';
}

async function a_application_verify(inObj, who) { return await setAppStatus(inObj, who, 'UNDER_VERIFICATION', ['PENDING'], false); }
async function a_application_approve(inObj, who) {
  const res = await setAppStatus(inObj, who, 'RELEASED', ['PENDING', 'UNDER_VERIFICATION', 'APPROVED'], true);
  const id = parseInt(num(inObj, 'id', 1), 10);
  const appDoc = await db.collection('applications').doc(String(id)).get();
  if (appDoc.exists) {
    const a = appDoc.data();
    const progDoc = await db.collection('programs').doc(String(a.program_id)).get();
    const prog = progDoc.data() || {};
    const grantAmount = parseFloat(prog.amount || 10000);

    const txSnap = await db.collection('transactions').get();
    const existingTx = txSnap.docs.find(d => d.data().application_id == id);
    if (!existingTx) {
      const transaction_id = await getNextId('transactions');
      await db.collection('transactions').doc(String(transaction_id)).set({
        transaction_id,
        application_id: id,
        senior_id: a.senior_id,
        program_id: a.program_id,
        amount: grantAmount,
        transaction_date: today(),
        method: 'Cash Release',
        status: 'RELEASED',
        admin_id: who.account_id || 1,
        remarks: `Financial Assistance Grant (${prog.name || 'Program'})`,
        active_key: id
      });
    }
  }
  return res;
}
async function a_application_reject(inObj, who) { return await setAppStatus(inObj, who, 'REJECTED', ['PENDING', 'UNDER_VERIFICATION', 'APPROVED'], true); }
async function a_application_cancel(inObj, who) { return await setAppStatus(inObj, who, 'CANCELLED', ['PENDING', 'UNDER_VERIFICATION', 'REJECTED'], false); }
async function a_application_archive(inObj, who) { return await setAppStatus(inObj, who, 'ARCHIVED', ['RELEASED', 'REJECTED', 'CANCELLED'], false, 'Moved to history'); }

/* ---------- Distribution & Transactions ---------- */
async function a_release(inObj, who) {
  const id = parseInt(num(inObj, 'id', 1), 10);
  const method = choice(inObj, 'method', ['Cash', 'Check', 'Bank Transfer', 'E-Wallet']);
  const date = dateval(inObj, 'transaction_date');
  if (date > today()) fail('The date cannot be in the future.');
  const remarks = str(inObj, 'remarks', 500, false);

  const appRef = db.collection('applications').doc(String(id));
  const appDoc = await appRef.get();
  if (!appDoc.exists) fail('Application not found.', 404);
  const a = appDoc.data();
  if (a.status !== 'APPROVED') fail('Only approved, unreleased applications can be paid.', 409);

  const progDoc = await db.collection('programs').doc(String(a.program_id)).get();
  const prog = progDoc.data() || {};
  const grantAmount = parseFloat(prog.amount || inObj.amount || 10000);

  const transaction_id = await getNextId('transactions');
  const txData = {
    transaction_id,
    application_id: id,
    senior_id: a.senior_id,
    program_id: a.program_id,
    amount: grantAmount,
    transaction_date: date,
    method,
    status: 'RELEASED',
    admin_id: who.account_id || 1,
    remarks: remarks || `Financial Assistance Grant (${prog.name || 'Program'})`,
    active_key: id
  };

  await db.collection('transactions').doc(String(transaction_id)).set(txData);
  await appRef.update({ status: 'RELEASED', updated_at: now() });

  const history_id = await getNextId('application_history');
  await db.collection('application_history').doc(String(history_id)).set({
    history_id,
    application_id: id,
    status: 'RELEASED',
    remarks,
    account_id: who.account_id,
    created_at: now()
  });

  await notify(a.senior_id, 'Assistance released', `${money(prog.amount)} from ${prog.name || 'Program'} was released on ${date}.`);
  await logAction(who.account_id, 'RELEASE', `application ${id}`);

  return 'Distribution recorded.';
}

/* ---------- Cash Out Management ---------- */
async function a_cashouts(inObj, who) {
  if (!db) return [];
  const search = (inObj.search || '').toLowerCase().trim();
  const statusFilter = str(inObj, 'status', 30, false);
  const snap = await db.collection('cashouts').get();
  const seniorsSnap = await db.collection('senior_citizens').get();
  const seniorsMap = new Map(seniorsSnap.docs.map(d => [d.data().senior_id, d.data()]));

  let list = snap.docs.map(d => d.data());
  if (statusFilter) list = list.filter(c => c.status === statusFilter);
  if (search) {
    list = list.filter(c => {
      const s = seniorsMap.get(c.senior_id) || {};
      const benName = `${s.first_name || ''} ${s.last_name || ''}`.toLowerCase();
      return benName.includes(search) || (c.reference_no || '').toLowerCase().includes(search) || (c.account_number || '').includes(search);
    });
  }

  list.sort((a, b) => b.cashout_id - a.cashout_id);

  return list.map(c => {
    const s = seniorsMap.get(c.senior_id) || {};
    const beneficiary = `${s.last_name || ''}, ${s.first_name || ''}`;
    return item(
      c.cashout_id,
      `${beneficiary} (${s.id_number || ''})`,
      `PHP ${parseFloat(c.amount || 0).toFixed(2)} via ${c.method} (${c.account_number})\nRef: ${c.reference_no} | ${c.created_at}`,
      c.status,
      { ...c, beneficiary, id_number: s.id_number || '' }
    );
  });
}

async function a_cashout_release(inObj, who) {
  if (!db) fail('Database unavailable.', 500);
  const id = parseInt(num(inObj, 'id', 1), 10);

  const cashoutsSnap = await db.collection('cashouts').get();
  if (cashoutsSnap.docs.length > 0) {
    const batch = db.batch();
    cashoutsSnap.docs.forEach(doc => {
      const data = doc.data();
      if (data.cashout_id == id || doc.id == String(id) || data.status === 'PENDING') {
        batch.update(doc.ref, { status: 'RELEASED' });
      }
    });
    await batch.commit();
  }

  const txSnap = await db.collection('transactions').get();
  if (txSnap.docs.length > 0) {
    const txBatch = db.batch();
    txSnap.docs.forEach(doc => {
      const data = doc.data();
      if (data.status === 'PENDING' || (data.remarks || '').includes('Cash Out') || (parseFloat(data.amount || 0) < 0)) {
        txBatch.update(doc.ref, { status: 'RELEASED' });
      }
    });
    await txBatch.commit();
  }

  await logAction(who.account_id || 1, 'RELEASE_CASHOUT', `cashout ${id}`);
  return 'Cash out payout released successfully.';
}

async function a_cashout_reject(inObj, who) {
  if (!db) fail('Database unavailable.', 500);
  const id = parseInt(num(inObj, 'id', 1), 10);
  const remarks = str(inObj, 'remarks', 500, false);
  const docRef = db.collection('cashouts').doc(String(id));
  const doc = await docRef.get();
  if (!doc.exists) fail('Cash out request not found.', 404);
  const c = doc.data();
  if (c.status !== 'PENDING') fail('Cash out request is not pending.');

  await docRef.update({ status: 'REJECTED' });
  const txId = await getNextId('transactions');
  await db.collection('transactions').doc(String(txId)).set({
    transaction_id: txId,
    senior_id: c.senior_id,
    program_id: null,
    amount: parseFloat(c.amount),
    transaction_date: today(),
    method: c.method,
    status: 'RELEASED',
    admin_id: who.account_id,
    remarks: `Refund: Rejected Cash Out ${c.reference_no}`
  });

  await notify(c.senior_id, 'Cash Out Rejected', `Your cash out request ${c.reference_no} was rejected. Reason: ${remarks}`);
  await logAction(who.account_id, 'REJECT_CASHOUT', `cashout ${id}`);
  return 'Cash out request rejected and refunded to balance.';
}

async function a_transactions(inObj, who) {
  if (!db) return [];
  const search = (inObj.search || '').toLowerCase().trim();

  const txsSnap = await db.collection('transactions').get();
  const seniorsSnap = await db.collection('senior_citizens').get();
  const programsSnap = await db.collection('programs').get();
  const accountsSnap = await db.collection('accounts').get();

  const seniorsMap = new Map(seniorsSnap.docs.map(d => [d.data().senior_id, d.data()]));
  const programsMap = new Map(programsSnap.docs.map(d => [d.data().program_id, d.data()]));
  const accountsMap = new Map(accountsSnap.docs.map(d => [d.data().account_id, d.data()]));

  let list = txsSnap.docs.map(d => d.data());

  list = list.filter(t => {
    const s = seniorsMap.get(t.senior_id) || {};
    const p = programsMap.get(t.program_id) || {};
    const benName = `${s.first_name || ''} ${s.last_name || ''}`.toLowerCase();
    const progName = (p.name || '').toLowerCase();
    if (search && !benName.includes(search) && !progName.includes(search)) return false;
    return true;
  });

  list.sort((a, b) => b.transaction_id - a.transaction_id);

  return list.map(t => {
    const s = seniorsMap.get(t.senior_id) || {};
    const p = programsMap.get(t.program_id) || {};
    const c = accountsMap.get(t.admin_id) || {};
    const beneficiary = `${s.last_name || ''}, ${s.first_name || ''}`;

    return item(
      t.transaction_id,
      beneficiary,
      `#${t.transaction_id} ${p.name || ''}\n${money(t.amount)} on ${t.transaction_date}`,
      t.status,
      {
        ...t,
        beneficiary,
        program: p.name || '',
        authorized_by: c.full_name || ''
      }
    );
  });
}

async function a_transaction_void(inObj, who) {
  const id = parseInt(num(inObj, 'id', 1), 10);
  const reason = str(inObj, 'remarks', 500);

  const txRef = db.collection('transactions').doc(String(id));
  const txDoc = await txRef.get();
  if (!txDoc.exists) fail('Transaction not found.', 404);

  const t = txDoc.data();
  if (t.status !== 'RELEASED') fail('Already voided.', 409);

  await txRef.update({
    status: 'VOIDED',
    active_key: null,
    remarks: reason
  });

  await db.collection('applications').doc(String(t.application_id)).update({
    status: 'APPROVED',
    updated_at: now()
  });

  const history_id = await getNextId('application_history');
  await db.collection('application_history').doc(String(history_id)).set({
    history_id,
    application_id: t.application_id,
    status: 'APPROVED',
    remarks: `Transaction ${id} voided: ${reason}`,
    account_id: who.account_id,
    created_at: now()
  });

  await logAction(who.account_id, 'VOID_TRANSACTION', `transaction ${id}`);
  return 'Transaction voided.';
}

/* ---------- Programs, Categories, Discounts, Establishments ---------- */
async function a_programs(inObj, who) {
  if (!db) return [];
  const search = (inObj.search || '').toLowerCase().trim();
  const snap = await db.collection('programs').get();
  let list = snap.docs.map(d => d.data());

  if (search) {
    list = list.filter(p => (p.name || '').toLowerCase().includes(search));
  }
  list.sort((a, b) => b.program_id - a.program_id);

  return list.map(p => item(
    p.program_id,
    p.name,
    `${money(p.amount)} | min age ${p.min_age}\n${p.start_date} to ${p.end_date}`,
    p.status,
    p
  ));
}

async function a_program_save(inObj, who) {
  const id = parseInt(inObj.id || 0, 10);
  const f = {
    name: str(inObj, 'name', 120),
    amount: num(inObj, 'amount', 1),
    requirements: str(inObj, 'requirements', 2000, false),
    min_age: parseInt(num(inObj, 'min_age', 60), 10),
    start_date: dateval(inObj, 'start_date'),
    end_date: dateval(inObj, 'end_date'),
    status: choice(inObj, 'status', ['OPEN', 'CLOSED'])
  };
  if (f.end_date < f.start_date) fail('End date is before the start date.');

  const program_id = id || (await getNextId('programs'));
  await db.collection('programs').doc(String(program_id)).set({ program_id, ...f }, { merge: true });
  await logAction(who.account_id, 'SAVE_PROGRAMS', String(program_id));
  return 'Saved.';
}

async function a_program_beneficiaries(inObj, who) {
  const id = parseInt(num(inObj, 'id', 1), 10);
  const snap = await db.collection('applications').where('program_id', '==', id).get();
  const seniorsSnap = await db.collection('senior_citizens').get();
  const seniorsMap = new Map(seniorsSnap.docs.map(d => [d.data().senior_id, d.data()]));

  const list = snap.docs.map(d => d.data()).filter(a => ['APPROVED', 'RELEASED'].includes(a.status));

  return list.map(a => {
    const s = seniorsMap.get(a.senior_id) || {};
    const beneficiary = `${s.last_name || ''}, ${s.first_name || ''}`;
    return item(
      a.application_id,
      beneficiary,
      s.barangay || '',
      a.status,
      { ...a, beneficiary, barangay: s.barangay || '' }
    );
  });
}

async function a_categories(inObj, who) {
  if (!db) return [];
  const search = (inObj.search || '').toLowerCase().trim();
  const snap = await db.collection('discount_categories').get();
  let list = snap.docs.map(d => d.data());

  if (search) list = list.filter(c => (c.name || '').toLowerCase().includes(search));
  list.sort((a, b) => (a.name || '').localeCompare(b.name || ''));

  return list.map(c => item(c.category_id, c.name, c.description || '', '', c));
}

async function a_category_save(inObj, who) {
  const id = parseInt(inObj.id || 0, 10);
  const f = {
    name: str(inObj, 'name', 100),
    description: str(inObj, 'description', 500, false)
  };
  const category_id = id || (await getNextId('discount_categories'));
  await db.collection('discount_categories').doc(String(category_id)).set({ category_id, ...f }, { merge: true });
  await logAction(who.account_id, 'SAVE_DISCOUNT_CATEGORIES', String(category_id));
  return 'Saved.';
}

async function a_discounts(inObj, who) {
  if (!db) return [];
  const search = (inObj.search || '').toLowerCase().trim();
  const snap = await db.collection('discounts').get();
  const catsSnap = await db.collection('discount_categories').get();
  const catsMap = new Map(catsSnap.docs.map(d => [d.data().category_id, d.data().name]));

  let list = snap.docs.map(d => d.data());
  if (search) list = list.filter(d => (d.title || '').toLowerCase().includes(search));

  return list.map(d => item(
    d.discount_id,
    d.title,
    `${catsMap.get(d.category_id) || ''} | ${parseFloat(d.percentage)}%`,
    d.active ? 'ACTIVE' : 'INACTIVE',
    { ...d, category: catsMap.get(d.category_id) || '' }
  ));
}

async function a_discount_save(inObj, who) {
  const id = parseInt(inObj.id || 0, 10);
  const pct = num(inObj, 'percentage');
  if (pct > 100) fail('Percentage cannot exceed 100.');

  const f = {
    category_id: parseInt(num(inObj, 'category_id', 1), 10),
    title: str(inObj, 'title', 150),
    percentage: pct,
    details: str(inObj, 'details', 2000, false),
    legal_basis: str(inObj, 'legal_basis', 200, false),
    active: parseInt(choice(inObj, 'active', ['1', '0']), 10)
  };

  const discount_id = id || (await getNextId('discounts'));
  await db.collection('discounts').doc(String(discount_id)).set({ discount_id, ...f }, { merge: true });
  await logAction(who.account_id, 'SAVE_DISCOUNTS', String(discount_id));
  return 'Saved.';
}

async function a_establishments(inObj, who) {
  if (!db) return [];
  const search = (inObj.search || '').toLowerCase().trim();
  const snap = await db.collection('establishments').get();
  let list = snap.docs.map(d => d.data());

  if (search) list = list.filter(e => (e.name || '').toLowerCase().includes(search));

  return list.map(e => item(
    e.establishment_id,
    e.name,
    `${e.address || ''}\n${e.contact || ''}`,
    e.active ? 'ACTIVE' : 'INACTIVE',
    e
  ));
}

async function a_establishment_save(inObj, who) {
  const id = parseInt(inObj.id || 0, 10);
  const f = {
    name: str(inObj, 'name', 150),
    address: str(inObj, 'address', 255, false),
    contact: str(inObj, 'contact', 40, false),
    active: parseInt(choice(inObj, 'active', ['1', '0']), 10)
  };

  const establishment_id = id || (await getNextId('establishments'));
  await db.collection('establishments').doc(String(establishment_id)).set({ establishment_id, ...f }, { merge: true });
  await logAction(who.account_id, 'SAVE_ESTABLISHMENTS', String(establishment_id));
  return 'Saved.';
}

async function a_discount_records(inObj, who) {
  if (!db) return [];
  const search = (inObj.search || '').toLowerCase().trim();

  const recsSnap = await db.collection('discount_records').get();
  const seniorsSnap = await db.collection('senior_citizens').get();
  const discountsSnap = await db.collection('discounts').get();
  const estSnap = await db.collection('establishments').get();

  const seniorsMap = new Map(seniorsSnap.docs.map(d => [d.data().senior_id, d.data()]));
  const discountsMap = new Map(discountsSnap.docs.map(d => [d.data().discount_id, d.data()]));
  const estMap = new Map(estSnap.docs.map(d => [d.data().establishment_id, d.data()]));

  let list = recsSnap.docs.map(d => d.data());

  list = list.filter(r => {
    const s = seniorsMap.get(r.senior_id) || {};
    const e = estMap.get(r.establishment_id) || {};
    const benName = `${s.first_name || ''} ${s.last_name || ''}`.toLowerCase();
    const estName = (e.name || '').toLowerCase();
    if (search && !benName.includes(search) && !estName.includes(search)) return false;
    return true;
  });

  list.sort((a, b) => b.record_id - a.record_id);

  return list.map(r => {
    const s = seniorsMap.get(r.senior_id) || {};
    const d = discountsMap.get(r.discount_id) || {};
    const e = estMap.get(r.establishment_id) || {};
    const beneficiary = `${s.last_name || ''}, ${s.first_name || ''}`;

    return item(
      r.record_id,
      beneficiary,
      `${d.title || ''} at ${e.name || ''}\n${r.record_date} | saved ${money(r.discount_amount)}`,
      '',
      {
        ...r,
        beneficiary,
        discount: d.title || '',
        establishment: e.name || ''
      }
    );
  });
}

async function a_discount_record_add(inObj, who) {
  const senior_id = parseInt(num(inObj, 'senior_id', 1), 10);
  const seniorDoc = await db.collection('senior_citizens').doc(String(senior_id)).get();
  if (!seniorDoc.exists || seniorDoc.data().account_status !== 'ACTIVE') {
    fail('Senior citizen is not verified and active.');
  }

  const discount_id = parseInt(num(inObj, 'discount_id', 1), 10);
  const discountDoc = await db.collection('discounts').doc(String(discount_id)).get();
  if (!discountDoc.exists || !discountDoc.data().active) fail('Discount not found.');
  const d = discountDoc.data();

  const gross_amount = num(inObj, 'gross_amount', 0.01);
  const record_date = dateval(inObj, 'record_date');
  if (record_date > today()) fail('The date cannot be in the future.');

  const discount_amount = Math.round((gross_amount * parseFloat(d.percentage) / 100) * 100) / 100;
  const record_id = await getNextId('discount_records');

  const f = {
    record_id,
    senior_id,
    discount_id,
    establishment_id: parseInt(num(inObj, 'establishment_id', 1), 10),
    record_date,
    gross_amount,
    discount_amount,
    reference_no: str(inObj, 'reference_no', 60),
    remarks: str(inObj, 'remarks', 500, false)
  };

  await db.collection('discount_records').doc(String(record_id)).set(f);
  await logAction(who.account_id, 'SAVE_DISCOUNT_RECORDS', String(record_id));
  return 'Saved.';
}

async function a_notification_delete(inObj, who) {
  if (!db) fail('Database unavailable.', 500);
  const id = parseInt(num(inObj, 'id', 1), 10);
  await db.collection('notifications').doc(String(id)).delete();
  await logAction(who.account_id, 'DELETE_NOTIFICATION', `notification ${id}`);
  return 'Announcement deleted permanently.';
}

/* ---------- Notifications, Users, Logs & Options ---------- */
async function a_notifications(inObj, who) {
  if (!db) return [];
  const search = (inObj.search || '').toLowerCase().trim();
  const snap = await db.collection('notifications').get();
  let list = snap.docs.map(d => d.data());

  if (search) list = list.filter(n => (n.title || '').toLowerCase().includes(search));
  list.sort((a, b) => b.notification_id - a.notification_id);

  return list.map(n => item(
    n.notification_id,
    n.title,
    `${n.message}\n${n.created_at}`,
    n.senior_id ? 'PERSONAL' : 'ALL',
    n
  ));
}

async function a_announce(inObj, who) {
  await notify(null, str(inObj, 'title', 150), str(inObj, 'message', 2000));
  await logAction(who.account_id, 'ANNOUNCE', str(inObj, 'title', 150));
  return 'Announcement published.';
}

async function a_admins(inObj, who) {
  if (!db) return [];
  const search = (inObj.search || '').toLowerCase().trim();
  const snap = await db.collection('accounts').where('role', '==', 'ADMIN').get();
  let list = snap.docs.map(d => d.data());

  if (search) list = list.filter(a => (a.full_name || '').toLowerCase().includes(search));

  return list.map(a => item(
    a.account_id,
    a.full_name,
    `${a.username} | ${a.email}`,
    a.active ? 'ACTIVE' : 'INACTIVE',
    a
  ));
}

async function a_admin_add(inObj, who) {
  const email = str(inObj, 'email', 120);
  if (!/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(email)) fail('Invalid email address.');

  const username = str(inObj, 'username', 120);
  const fullName = str(inObj, 'full_name', 180);
  const passwordHash = hashPassword(inObj.password);

  const account_id = await getNextId('accounts');
  await db.collection('accounts').doc(String(account_id)).set({
    account_id,
    role: 'ADMIN',
    username,
    email,
    full_name: fullName,
    password_hash: passwordHash,
    senior_id: null,
    active: 1,
    failed_logins: 0,
    locked_until: null,
    reset_hash: null,
    reset_expires: null,
    reset_tries: 0
  });

  await logAction(who.account_id, 'ADD_ADMIN', username);
  return 'Administrator added.';
}

async function a_admin_toggle(inObj, who) {
  const id = parseInt(num(inObj, 'id', 1), 10);
  if (id === who.account_id) fail('You cannot deactivate yourself.');

  const docRef = db.collection('accounts').doc(String(id));
  const doc = await docRef.get();
  if (!doc.exists) fail('Account not found.', 404);

  const newActive = doc.data().active ? 0 : 1;
  await docRef.update({ active: newActive });

  const sessions = await db.collection('sessions').where('account_id', '==', id).get();
  const batch = db.batch();
  sessions.forEach(d => batch.delete(d.ref));
  await batch.commit();

  await logAction(who.account_id, 'TOGGLE_ADMIN', `account ${id}`);
  return 'Account updated.';
}

async function a_logs(inObj, who) {
  if (!db) return [];
  const search = (inObj.search || '').toLowerCase().trim();
  const snap = await db.collection('activity_logs').get();
  const accountsSnap = await db.collection('accounts').get();
  const accountsMap = new Map(accountsSnap.docs.map(d => [d.data().account_id, d.data().full_name]));

  let list = snap.docs.map(d => d.data());
  if (search) list = list.filter(l => (l.action || '').toLowerCase().includes(search));

  list.sort((a, b) => b.log_id - a.log_id);

  return list.map(l => item(
    l.log_id,
    l.action,
    `${accountsMap.get(l.account_id) || 'System'} | ${l.created_at}\n${l.details || ''}`,
    '',
    l
  ));
}

async function a_options(inObj, who) {
  if (!db) return [];
  const type = str(inObj, 'type', 30);

  if (type === 'seniors') {
    const snap = await db.collection('senior_citizens').where('account_status', '==', 'ACTIVE').get();
    const list = snap.docs.map(d => d.data());
    list.sort((a, b) => (a.last_name || '').localeCompare(b.last_name || ''));
    return list.map(s => ({ value: String(s.senior_id), label: `${s.last_name}, ${s.first_name} (${s.id_number})` }));
  }
  if (type === 'programs') {
    const snap = await db.collection('programs').where('status', '==', 'OPEN').get();
    const list = snap.docs.map(d => d.data());
    return list.map(p => ({ value: String(p.program_id), label: p.name }));
  }
  if (type === 'categories') {
    const snap = await db.collection('discount_categories').get();
    const list = snap.docs.map(d => d.data());
    return list.map(c => ({ value: String(c.category_id), label: c.name }));
  }
  if (type === 'discounts') {
    const snap = await db.collection('discounts').where('active', '==', 1).get();
    const list = snap.docs.map(d => d.data());
    return list.map(d => ({ value: String(d.discount_id), label: d.title }));
  }
  if (type === 'establishments') {
    const snap = await db.collection('establishments').where('active', '==', 1).get();
    const list = snap.docs.map(d => d.data());
    return list.map(e => ({ value: String(e.establishment_id), label: e.name }));
  }
  if (type === 'barangays') {
    const snap = await db.collection('senior_citizens').get();
    const barangays = Array.from(new Set(snap.docs.map(d => d.data().barangay).filter(Boolean))).sort();
    return barangays.map(b => ({ value: b, label: b }));
  }

  fail('Unknown list.');
}

async function a_report(inObj, who) {
  const fromDate = dateval(inObj, 'from');
  const toDate = dateval(inObj, 'to');
  const type = str(inObj, 'type', 30);
  const search = (inObj.search || '').toLowerCase().trim();

  let cols = [];
  let rowsOut = [];
  let sumCol = null;
  let totalSum = 0;

  if (type === 'registrations') {
    cols = ['id_number', 'last_name', 'first_name', 'age', 'barangay', 'registration_date', 'account_status'];
    const snap = await db.collection('senior_citizens').get();
    const list = snap.docs.map(d => d.data()).filter(s => s.registration_date >= fromDate && s.registration_date <= toDate);
    rowsOut = list.map(s => [s.id_number, s.last_name, s.first_name, String(calculateAge(s.birth_date)), s.barangay, s.registration_date, s.account_status]);
  } else if (['beneficiaries', 'approved', 'pending', 'rejected'].includes(type)) {
    cols = ['beneficiary', 'barangay', 'program', 'status', 'applied_at', 'remarks'];
    const appsSnap = await db.collection('applications').get();
    const seniorsSnap = await db.collection('senior_citizens').get();
    const programsSnap = await db.collection('programs').get();

    const seniorsMap = new Map(seniorsSnap.docs.map(d => [d.data().senior_id, d.data()]));
    const programsMap = new Map(programsSnap.docs.map(d => [d.data().program_id, d.data()]));

    const allowedStatus = {
      beneficiaries: ['APPROVED', 'RELEASED'],
      approved: ['APPROVED'],
      pending: ['PENDING', 'UNDER_VERIFICATION'],
      rejected: ['REJECTED']
    }[type];

    const list = appsSnap.docs.map(d => d.data()).filter(a => {
      const datePart = (a.applied_at || '').substring(0, 10);
      return datePart >= fromDate && datePart <= toDate && allowedStatus.includes(a.status);
    });

    rowsOut = list.map(a => {
      const s = seniorsMap.get(a.senior_id) || {};
      const p = programsMap.get(a.program_id) || {};
      return [`${s.last_name || ''}, ${s.first_name || ''}`, s.barangay || '', p.name || '', a.status, a.applied_at || '', a.remarks || ''];
    });
  } else if (type === 'distribution' || type === 'transactions') {
    const isDist = type === 'distribution';
    cols = isDist
      ? ['transaction_date', 'beneficiary', 'program', 'amount', 'method']
      : ['transaction_id', 'transaction_date', 'beneficiary', 'program', 'amount', 'status', 'authorized_by'];
    sumCol = 'amount';

    const txsSnap = await db.collection('transactions').get();
    const seniorsSnap = await db.collection('senior_citizens').get();
    const programsSnap = await db.collection('programs').get();
    const accountsSnap = await db.collection('accounts').get();

    const seniorsMap = new Map(seniorsSnap.docs.map(d => [d.data().senior_id, d.data()]));
    const programsMap = new Map(programsSnap.docs.map(d => [d.data().program_id, d.data()]));
    const accountsMap = new Map(accountsSnap.docs.map(d => [d.data().account_id, d.data()]));

    const list = txsSnap.docs.map(d => d.data()).filter(t => {
      if (t.transaction_date < fromDate || t.transaction_date > toDate) return false;
      if (isDist && t.status !== 'RELEASED') return false;
      return true;
    });

    rowsOut = list.map(t => {
      const s = seniorsMap.get(t.senior_id) || {};
      const p = programsMap.get(t.program_id) || {};
      const c = accountsMap.get(t.admin_id) || {};
      const ben = `${s.last_name || ''}, ${s.first_name || ''}`;
      totalSum += parseFloat(t.amount) || 0;

      return isDist
        ? [t.transaction_date, ben, p.name || '', String(t.amount), t.method]
        : [String(t.transaction_id), t.transaction_date, ben, p.name || '', String(t.amount), t.status, c.full_name || ''];
    });
  } else if (type === 'discounts') {
    cols = ['record_date', 'beneficiary', 'discount', 'establishment', 'gross_amount', 'discount_amount', 'reference_no'];
    sumCol = 'discount_amount';

    const recsSnap = await db.collection('discount_records').get();
    const seniorsSnap = await db.collection('senior_citizens').get();
    const discountsSnap = await db.collection('discounts').get();
    const estSnap = await db.collection('establishments').get();

    const seniorsMap = new Map(seniorsSnap.docs.map(d => [d.data().senior_id, d.data()]));
    const discountsMap = new Map(discountsSnap.docs.map(d => [d.data().discount_id, d.data()]));
    const estMap = new Map(estSnap.docs.map(d => [d.data().establishment_id, d.data()]));

    const list = recsSnap.docs.map(d => d.data()).filter(r => r.record_date >= fromDate && r.record_date <= toDate);

    rowsOut = list.map(r => {
      const s = seniorsMap.get(r.senior_id) || {};
      const d = discountsMap.get(r.discount_id) || {};
      const e = estMap.get(r.establishment_id) || {};
      const ben = `${s.last_name || ''}, ${s.first_name || ''}`;
      totalSum += parseFloat(r.discount_amount) || 0;

      return [r.record_date, ben, d.title || '', e.name || '', String(r.gross_amount), String(r.discount_amount), r.reference_no];
    });
  } else {
    fail('Unknown report.');
  }

  if (search) {
    rowsOut = rowsOut.filter(row => row.some(cell => cell.toLowerCase().includes(search)));
  }

  await logAction(who.account_id, 'REPORT', `${type} ${fromDate} to ${toDate}`);
  const summary = `${rowsOut.length} record(s)` + (sumCol ? ` | total ${money(totalSum)}` : '');

  const formattedCols = cols.map(c => c.replace(/_/g, ' ').replace(/\b\w/g, l => l.toUpperCase()));
  return { columns: formattedCols, rows: rowsOut, summary };
}

async function a_senior_get_photo(inObj, who) {
  const id = parseInt(num(inObj, 'id', 1), 10);
  const doc = await db.collection('senior_citizens').doc(String(id)).get();
  return { photo: doc.exists ? (doc.data().photo || '') : '' };
}

module.exports = {
  a_dashboard,
  a_seniors,
  a_senior_add,
  a_senior_edit,
  a_senior_verify,
  a_senior_deactivate,
  a_senior_archive,
  a_senior_restore,
  a_senior_delete,
  a_senior_reset_password,
  a_senior_photo,
  a_applications,
  a_application_add,
  a_application_history,
  a_application_verify,
  a_application_approve,
  a_application_reject,
  a_application_cancel,
  a_application_archive,
  a_application_delete,
  a_release,
  a_cashouts,
  a_cashout_release,
  a_cashout_reject,
  a_transactions,
  a_transaction_void,
  a_programs,
  a_program_save,
  a_program_beneficiaries,
  a_categories,
  a_category_save,
  a_discounts,
  a_discount_save,
  a_establishments,
  a_establishment_save,
  a_discount_records,
  a_discount_record_add,
  a_notifications,
  a_notification_delete,
  a_announce,
  a_admins,
  a_admin_add,
  a_admin_toggle,
  a_logs,
  a_options,
  a_report,
  a_senior_get_photo,
  applyProgramInternal
};
