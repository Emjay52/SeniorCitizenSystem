const { db } = require('../firebase-config');
const {
  fail,
  now,
  today,
  item,
  num,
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

async function s_home(inObj, who) {
  if (!db) fail('Database unavailable.', 500);
  const id = who.senior_id;
  const s = await getSeniorDoc(id);

  const appsSnap = await db.collection('applications').where('senior_id', '==', id).get();
  const apps = appsSnap.docs.map(d => d.data());
  const pendingApps = apps.filter(a => ['PENDING', 'UNDER_VERIFICATION'].includes(a.status)).length;
  const approvedApps = apps.filter(a => ['APPROVED', 'RELEASED'].includes(a.status)).length;

  const txsSnap = await db.collection('transactions').where('senior_id', '==', id).get();
  const totalReceived = txsSnap.docs
    .map(d => d.data())
    .filter(t => t.status === 'RELEASED')
    .reduce((acc, t) => acc + (parseFloat(t.amount) || 0), 0);

  const notifs = await s_notifications(inObj, who);

  const cards = [
    { label: 'Account Status', value: s.account_status || 'PENDING' },
    { label: 'Verification', value: s.account_status === 'ACTIVE' ? 'Verified' : 'Pending' },
    { label: 'Total Apps', value: String(apps.length) },
    { label: 'Pending', value: String(pendingApps) },
    { label: 'Approved', value: String(approvedApps) },
    { label: 'Total Aid', value: money(totalReceived) }
  ];

  const quickActions = [
    { title: 'Apply for Assistance', subtitle: 'Browse active government assistance programs', route: 'my_programs', colorIndex: 0 },
    { title: 'My Applications & Tracking', subtitle: 'View submitted applications & status timeline', route: 'my_status', colorIndex: 1 },
    { title: 'Discounts & Privileges', subtitle: 'Explore statutory discounts and benefits', route: 'my_discounts', colorIndex: 2 },
    { title: 'Assistance Payout History', subtitle: 'View past assistance releases & receipts', route: 'my_history', colorIndex: 3 },
    { title: 'Notifications & Alerts', subtitle: 'System announcements & updates', route: 'my_notifications', colorIndex: 4 }
  ];

  return {
    cards,
    quickActions,
    charts: [],
    sections: [
      { title: 'Latest Announcements', items: notifs.slice(0, 5) }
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

  const list = snap.docs.map(d => d.data());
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
  const snap = await db.collection('transactions').where('senior_id', '==', who.senior_id).get();
  const progsSnap = await db.collection('programs').get();
  const progsMap = new Map(progsSnap.docs.map(d => [d.data().program_id, d.data()]));

  const list = snap.docs.map(d => d.data());
  list.sort((a, b) => b.transaction_id - a.transaction_id);

  return list.map(t => {
    const p = progsMap.get(t.program_id) || {};
    return item(
      t.transaction_id,
      p.name || 'Program',
      `${money(t.amount)} on ${t.transaction_date} (${t.method})`,
      t.status,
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
  const snap = await db.collection('notifications').get();
  let list = snap.docs.map(d => d.data());

  list = list.filter(n => n.senior_id === null || n.senior_id === undefined || n.senior_id === who.senior_id);
  list.sort((a, b) => b.notification_id - a.notification_id);

  return list.map(n => item(
    n.notification_id,
    n.title,
    `${n.message}\n${n.created_at}`,
    '',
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
  s_discounts,
  s_discount_history,
  s_notifications
};
