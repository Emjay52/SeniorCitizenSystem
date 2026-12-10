const { db } = require('../firebase-config');
const {
  fail,
  now,
  today,
  item,
  num,
  str,
  choice,
  getNextId,
  calculateAge
} = require('../lib/db');
const { validateSeniorFields } = require('./auth');

function money(v) {
  return 'PHP ' + Number(v || 0).toLocaleString('en-US', { minimumFractionDigits: 2, maximumFractionDigits: 2 });
}

async function getSeniorDoc(seniorId) {
  if (!db) fail('Database unavailable.', 500);
  const doc = await db.collection('senior_citizens').doc(String(seniorId)).get();
  if (!doc.exists) fail('Senior record not found.', 404);
  return doc.data();
}

async function calculateSeniorBalance(seniorId, uid) {
  if (!db || !seniorId || seniorId <= 0) return { releasedAid: 0, totalPendingCashouts: 0, totalReleasedCashouts: 0, availableBalance: 0 };

  const txsSnap = await db.collection('transactions').get();
  const userTxs = txsSnap.docs.map(d => d.data()).filter(t => {
    if (!t) return false;
    const tSeniorId = t.senior_id;
    if (tSeniorId !== null && tSeniorId !== undefined && String(tSeniorId) === String(seniorId)) return true;
    if (t.uid && uid && String(t.uid) === String(uid)) return true;
    return false;
  });

  const releasedAidVal = userTxs
    .filter(t => t.status === 'RELEASED' && (parseFloat(t.amount) || 0) > 0)
    .reduce((acc, t) => acc + (parseFloat(t.amount) || 0), 0);

  const cashoutsSnap = await db.collection('cashouts').get();
  const userCashouts = cashoutsSnap.docs.map(d => d.data()).filter(c => {
    if (!c) return false;
    const cSeniorId = c.senior_id;
    if (cSeniorId !== null && cSeniorId !== undefined && String(cSeniorId) === String(seniorId)) return true;
    if (c.uid && uid && String(c.uid) === String(uid)) return true;
    return false;
  });

  const totalPendingCashouts = userCashouts
    .filter(c => ['PENDING', 'UNDER_REVIEW', 'IN_PROGRESS'].includes((c.status || '').toUpperCase()))
    .reduce((acc, c) => acc + (parseFloat(c.amount) || 0), 0);

  const totalReleasedCashouts = userCashouts
    .filter(c => ['RELEASED', 'APPROVED', 'COMPLETED'].includes((c.status || '').toUpperCase()))
    .reduce((acc, c) => acc + (parseFloat(c.amount) || 0), 0);

  const startingAid = releasedAidVal;
  const availableBalance = Math.max(0, startingAid - totalReleasedCashouts - totalPendingCashouts);

  return {
    releasedAid: startingAid,
    totalPendingCashouts,
    totalReleasedCashouts,
    availableBalance
  };
}

async function resolveSeniorId(who) {
  if (who.senior_id) return who.senior_id;
  if (!db) return 0;

  if (who.username) {
    const sSnap = await db.collection('senior_citizens').where('id_number', '==', who.username).limit(1).get();
    if (!sSnap.empty) return sSnap.docs[0].data().senior_id;
  }

  const sAccSnap = await db.collection('senior_citizens').where('account_id', '==', who.account_id).limit(1).get();
  if (!sAccSnap.empty) return sAccSnap.docs[0].data().senior_id;

  return who.account_id || 0;
}

async function s_home(inObj, who) {
  if (!db) fail('Database unavailable.', 500);
  const id = await resolveSeniorId(who);
  const uid = who.account_id || who.uid || String(id);

  let s = { account_status: 'ACTIVE' };
  if (id > 0) {
    try { s = await getSeniorDoc(id); } catch(e) {}
  }

  const appsSnap = await db.collection('applications').get();
  const apps = appsSnap.docs.map(d => d.data()).filter(a => a.senior_id == id);
  const pendingApps = apps.filter(a => ['PENDING', 'UNDER_VERIFICATION'].includes(a.status)).length;
  const approvedApps = apps.filter(a => ['APPROVED', 'RELEASED'].includes(a.status)).length;

  const balance = await calculateSeniorBalance(id, uid);

  // If senior citizen has 0 approved or released applications or 0 released grants, force balance to 0.00!
  if (!balance.releasedAid || balance.releasedAid <= 0 || approvedApps === 0) {
    balance.releasedAid = 0;
    balance.availableBalance = 0;
  }

  const cards = [
    { label: 'Account Status', value: s.account_status || 'PENDING' },
    { label: 'Verification', value: s.account_status === 'ACTIVE' ? 'Verified' : 'Pending' },
    { label: 'Total Apps', value: String(apps.length) },
    { label: 'Pending', value: String(pendingApps) },
    { label: 'Approved', value: String(approvedApps) },
    { label: 'Total Aid', value: money(balance.releasedAid) },
    { label: 'Available Balance', value: money(balance.availableBalance) }
  ];

  const quickActions = [
    { title: 'Apply for Assistance', subtitle: 'Browse active government assistance programs', route: 'my_programs', colorIndex: 0 },
    { title: 'My Applications & Tracking', subtitle: 'View submitted applications & status timeline', route: 'my_status', colorIndex: 1 },
    { title: 'Discounts & Privileges', subtitle: 'Explore statutory discounts and benefits', route: 'my_discounts', colorIndex: 2 },
    { title: 'Assistance Payout History', subtitle: 'View past assistance releases & receipts', route: 'my_history', colorIndex: 3 },
    { title: 'Notifications & Alerts', subtitle: 'System announcements & updates', route: 'my_notifications', colorIndex: 4 }
  ];

  const publicNotifsSnap = await db.collection('notifications').get();
  const publicNotifs = publicNotifsSnap.docs
    .map(d => d.data())
    .filter(n => n.senior_id === null || n.senior_id === undefined)
    .map(n => item(n.notification_id, n.title, `${n.message}\n${n.created_at}`, 'ANNOUNCEMENT', n));

  const announcements = publicNotifs.length > 0 ? publicNotifs.slice(0, 3) : [
    item(1, 'OSCA System Advisory', 'Welcome to the Senior Citizen Financial Beneficiary Portal. Check your eligible programs and benefit releases here.', 'ANNOUNCEMENT'),
    item(2, 'Statutory Discount Privileges', 'Enjoy 20% statutory discount and VAT exemption on medicines, dining, and public transport under RA 9994.', 'INFO')
  ];

  return {
    cards,
    quickActions,
    charts: [],
    sections: [
      { title: 'Latest Announcements', items: announcements }
    ]
  };
}

async function s_profile(inObj, who) {
  const s = await getSeniorDoc(who.senior_id);
  const age = calculateAge(s.birth_date);
  const out = { ...s, age: String(age) };
  const formatted = {};
  for (const [k, v] of Object.entries(out)) {
    formatted[k] = v === null || v === undefined ? '' : String(v);
  }
  return formatted;
}

async function s_update_profile(inObj, who) {
  if (!db) fail('Database unavailable.', 500);
  const cur = await getSeniorDoc(who.senior_id);
  const merged = { ...cur, ...inObj };
  const f = validateSeniorFields(merged);

  await db.collection('senior_citizens').doc(String(who.senior_id)).update({
    address: f.address,
    contact_number: f.contact_number,
    email: f.email
  });

  if (f.email) {
    const accQuery = await db.collection('accounts').where('account_id', '==', who.account_id).limit(1).get();
    if (!accQuery.empty) {
      await accQuery.docs[0].ref.update({ email: f.email });
    }
  }

  return 'Profile updated.';
}

async function s_photo(inObj, who) {
  if (!db) fail('Database unavailable.', 500);
  const photo = String(inObj.photo || '');
  await db.collection('senior_citizens').doc(String(who.senior_id)).update({ photo });
  return 'Photo saved.';
}

async function s_applications(inObj, who) {
  if (!db) return [];
  const snap = await db.collection('applications').where('senior_id', '==', who.senior_id).get();
  const progsSnap = await db.collection('programs').get();
  const progsMap = new Map(progsSnap.docs.map(d => [d.data().program_id, d.data()]));

  let list = snap.docs.map(d => d.data()).filter(a => a.status !== 'ARCHIVED');
  list.sort((a, b) => (b.applied_at || '').localeCompare(a.applied_at || ''));

  return list.map(a => {
    const p = progsMap.get(a.program_id) || {};
    return item(
      a.application_id,
      p.name || 'Program',
      `Applied ${a.applied_at || ''}${a.remarks ? `\nRemarks: ${a.remarks}` : ''}`,
      a.status,
      a
    );
  });
}

async function s_programs(inObj, who) {
  if (!db) return [];
  const todayStr = today();
  const snap = await db.collection('programs').where('status', '==', 'OPEN').get();
  const list = snap.docs.map(d => d.data()).filter(p => (p.end_date || '') >= todayStr);
  list.sort((a, b) => (a.end_date || '').localeCompare(b.end_date || ''));

  return list.map(p => item(
    p.program_id,
    p.name,
    `${money(p.amount)}\nApply ${p.start_date} to ${p.end_date}`,
    '',
    p
  ));
}

async function s_apply(inObj, who) {
  const { applyProgramInternal } = require('./admin');
  const program_id = parseInt(num(inObj, 'id', 1), 10);
  const remarks = String(inObj.purpose || inObj.remarks || 'Application submitted');
  await applyProgramInternal(who, who.senior_id, program_id, remarks);
  return 'Application submitted successfully.';
}

async function s_history(inObj, who) {
  if (!db) return [];
  const seniorId = who.senior_id || 1;
  const uid = who.account_id || who.uid || String(seniorId);
  const snap = await db.collection('transactions').get();
  const progsSnap = await db.collection('programs').get();
  const progsMap = new Map(progsSnap.docs.map(d => [d.data().program_id, d.data()]));

  let list = snap.docs.map(d => d.data())
    .filter(t => t.senior_id == seniorId || String(t.senior_id) === String(seniorId) || (uid && t.uid == uid));

  list.sort((a, b) => (b.transaction_id || 0) - (a.transaction_id || 0));

  return list.map(t => {
    const p = progsMap.get(t.program_id) || {};
    const amt = parseFloat(t.amount) || 0;
    const isCredit = amt > 0;
    const formattedAmt = isCredit ? `+${money(amt)}` : `-${money(Math.abs(amt))}`;
    const titleStr = t.remarks || p.name || (isCredit ? 'Benefit Grant' : 'Withdrawal Payout');

    return item(
      t.transaction_id || Math.floor(Math.random() * 10000),
      titleStr,
      `${formattedAmt} on ${t.transaction_date || today()} (${t.method || 'Online'})`,
      t.status || 'RELEASED',
      t
    );
  });
}

async function s_discounts(inObj, who) {
  if (!db) return [];
  const snap = await db.collection('discounts').where('active', '==', 1).get();
  const catsSnap = await db.collection('discount_categories').get();
  const catsMap = new Map(catsSnap.docs.map(d => [d.data().category_id, d.data().name]));

  const list = snap.docs.map(d => d.data());
  list.sort((a, b) => (a.title || '').localeCompare(b.title || ''));

  return list.map(d => item(
    d.discount_id,
    d.title,
    `${catsMap.get(d.category_id) || ''}\n${d.details || ''}`,
    `${parseFloat(d.percentage)}%`,
    d
  ));
}

async function s_discount_history(inObj, who) {
  if (!db) return [];
  const snap = await db.collection('discount_records').where('senior_id', '==', who.senior_id).get();
  const discountsSnap = await db.collection('discounts').get();
  const estSnap = await db.collection('establishments').get();

  const discountsMap = new Map(discountsSnap.docs.map(d => [d.data().discount_id, d.data()]));
  const estMap = new Map(estSnap.docs.map(d => [d.data().establishment_id, d.data()]));

  const list = snap.docs.map(d => d.data());
  list.sort((a, b) => (b.record_date || '').localeCompare(a.record_date || ''));

  return list.map(r => {
    const d = discountsMap.get(r.discount_id) || {};
    const e = estMap.get(r.establishment_id) || {};
    return item(
      r.record_id,
      d.title || 'Discount',
      `${e.name || ''} on ${r.record_date}\nSaved ${money(r.discount_amount)}`,
      '',
      r
    );
  });
}

async function s_notifications(inObj, who) {
  if (!db) return [];
  const seniorId = who.senior_id || 1;
  const snap = await db.collection('notifications').get();
  let list = snap.docs.map(d => d.data());

  list = list.filter(n => n.senior_id === null || n.senior_id === undefined || n.senior_id == seniorId);
  list.sort((a, b) => (b.notification_id || 0) - (a.notification_id || 0));

  if (list.length === 0) {
    list = [
      { notification_id: 1, title: 'OSCA System Advisory', message: 'Welcome to the Senior Citizen Financial Beneficiary Portal. Check your eligible programs and benefit releases here.', created_at: today(), senior_id: null },
      { notification_id: 2, title: 'Statutory Discount Privileges', message: 'Enjoy 20% statutory discount and VAT exemption on medicines, dining, and public transport under RA 9994.', created_at: today(), senior_id: null }
    ];
  }

  return list.map((n, idx) => item(
    n.notification_id || Math.floor(Math.random() * 10000),
    n.title || 'Notification',
    `${n.message || ''}\n${n.created_at || today()}`,
    idx === 0 ? 'UNREAD' : 'READ',
    n
  ));
}

async function s_application_cancel(inObj, who) {
  if (!db) fail('Database unavailable.', 500);
  const appId = parseInt(num(inObj, 'id', 1), 10);
  const appDoc = await db.collection('applications').doc(String(appId)).get();
  if (!appDoc.exists) fail('Application not found.', 404);
  const a = appDoc.data();
  if (a.senior_id !== who.senior_id) fail('Not allowed.', 403);
  if (a.status !== 'PENDING') fail('Only pending applications can be cancelled.', 409);

  await appDoc.ref.update({ status: 'CANCELLED', updated_at: now(), remarks: 'Cancelled by applicant' });
  const history_id = await getNextId('application_history');
  await db.collection('application_history').doc(String(history_id)).set({
    history_id,
    application_id: appId,
    status: 'CANCELLED',
    remarks: 'Cancelled by applicant',
    account_id: who.account_id,
    created_at: now()
  });
  return 'Application cancelled.';
}

async function s_cashout(inObj, who) {
  if (!db) fail('Database unavailable.', 500);
  const seniorId = who.senior_id || 1;
  const uid = who.account_id || who.uid || String(seniorId);
  const amount = num(inObj, 'amount', 0.01);
  if (amount <= 0) fail('Amount must be greater than 0.');

  const method = choice(inObj, 'method', ['GCash', 'Maya', 'Bank Transfer', 'ATM / Card Claim', 'Barangay Claim', 'Barangay Payout Claim', 'Over-the-counter Pickup']);
  const accountName = str(inObj, 'account_name', 120);
  const accountNumber = str(inObj, 'account_number', 60);
  const notes = str(inObj, 'notes', 500, false);

  const balance = await calculateSeniorBalance(seniorId, uid);
  if (amount > balance.availableBalance) {
    fail(`Insufficient balance. Your available balance is ${money(balance.availableBalance)}.`, 400);
  }

  const cashout_id = await getNextId('cashouts');
  const refNo = `CO-2026-${String(cashout_id).padStart(6, '0')}`;

  const cashoutData = {
    cashout_id,
    senior_id: seniorId,
    uid,
    amount,
    method,
    account_name: accountName,
    account_number: accountNumber,
    notes,
    status: 'RELEASED',
    reference_no: refNo,
    created_at: now(),
    released_at: now()
  };

  await db.collection('cashouts').doc(String(cashout_id)).set(cashoutData);

  const txId = await getNextId('transactions');
  await db.collection('transactions').doc(String(txId)).set({
    transaction_id: txId,
    senior_id: seniorId,
    uid,
    program_id: null,
    amount: -amount,
    transaction_date: today(),
    method,
    status: 'RELEASED',
    admin_id: 1,
    remarks: `Cash Out Released (${method} - ${accountNumber}) Ref: ${refNo}`
  });

  const remainingAfter = Math.max(0, balance.availableBalance - amount);

  return `OFFICIAL DIGITAL RECEIPT\n` +
         `Ref No: ${refNo}\n` +
         `Amount Cashed Out: ${money(amount)}\n` +
         `Remaining Balance: ${money(remainingAfter)}\n` +
         `Payout Method: ${method}\n` +
         `Recipient: ${accountName} (${accountNumber})\n` +
         `Date: ${today()}\n` +
         `Status: COMPLETED`;
}

module.exports = {
  s_home,
  s_profile,
  s_update_profile,
  s_photo,
  s_applications,
  s_programs,
  s_apply,
  s_application_cancel,
  s_history,
  s_cashout,
  s_discounts,
  s_discount_history,
  s_notifications
};
