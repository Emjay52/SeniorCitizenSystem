const { db } = require('../firebase-config');
const { hashPassword, getNextId, now, today } = require('../lib/db');

async function seed() {
  if (!db) {
    console.error('Error: Firestore database instance not found. Make sure serviceAccountKey.json is provided.');
    process.exit(1);
  }

  console.log('Seeding initial Firebase Firestore database records...');

  // 1. Create Default Admin
  const adminPassword = process.env.ADMIN_PASSWORD || 'Admin1234';
  const accountsSnap = await db.collection('accounts').where('username', '==', 'admin').limit(1).get();

  if (accountsSnap.empty) {
    const account_id = await getNextId('accounts');
    await db.collection('accounts').doc(String(account_id)).set({
      account_id,
      role: 'ADMIN',
      username: 'admin',
      email: 'admin@example.com',
      full_name: 'System Administrator',
      password_hash: hashPassword(adminPassword),
      senior_id: null,
      active: 1,
      failed_logins: 0,
      locked_until: null,
      reset_hash: null,
      reset_expires: null,
      reset_tries: 0
    });
    console.log(`[Seed] Created default admin account (username: admin, password: ${adminPassword})`);
  } else {
    console.log('[Seed] Admin account already exists.');
  }

  // 2. Sample Active Assistance Programs
  const samplePrograms = [
    { id: 1, name: 'Social Pension for Indigent Senior Citizens (Q1)', amount: 3000, requirements: 'Valid Senior ID, Barangay Certificate of Indigency', min_age: 60, start_date: '2026-01-01', end_date: '2026-12-31', status: 'OPEN' },
    { id: 2, name: 'Medical & Emergency Financial Assistance', amount: 5000, requirements: 'Doctor Prescription, Medical Abstract, Senior Citizen ID', min_age: 60, start_date: '2026-01-01', end_date: '2026-12-31', status: 'OPEN' },
    { id: 3, name: 'Senior Citizen Burial Assistance Grant', amount: 10000, requirements: 'Death Certificate, Senior Citizen ID, Claiming Relative ID', min_age: 60, start_date: '2026-01-01', end_date: '2026-12-31', status: 'OPEN' }
  ];

  for (const prog of samplePrograms) {
    const ref = db.collection('programs').doc(String(prog.id));
    const doc = await ref.get();
    if (!doc.exists) {
      await ref.set({ program_id: prog.id, ...prog });
    }
  }
  console.log('[Seed] Sample assistance programs initialized.');

  // 3. Discount Categories
  const categories = [
    { id: 1, name: 'Health', description: 'Medicines, medical and dental services' },
    { id: 2, name: 'Transportation', description: 'Public transport fares' },
    { id: 3, name: 'Food, Lodging and Recreation', description: 'Restaurants, hotels, leisure' },
    { id: 4, name: 'Basic Goods and Utilities', description: 'Groceries, water, electricity' },
    { id: 5, name: 'Funeral', description: 'Funeral and burial services' }
  ];

  for (const cat of categories) {
    const ref = db.collection('discount_categories').doc(String(cat.id));
    const doc = await ref.get();
    if (!doc.exists) {
      await ref.set({ category_id: cat.id, name: cat.name, description: cat.description });
    }
  }
  console.log('[Seed] Discount categories initialized.');

  // 4. Discounts
  const discounts = [
    { id: 1, category_id: 1, title: 'Medicines and medical services', percentage: 20, details: '20% discount and VAT exemption for the exclusive use of the senior citizen.', legal_basis: 'RA 9994', active: 1 },
    { id: 2, category_id: 2, title: 'Land, air and sea fares', percentage: 20, details: '20% discount and VAT exemption on covered fares.', legal_basis: 'RA 9994', active: 1 },
    { id: 3, category_id: 3, title: 'Restaurants, hotels and recreation', percentage: 20, details: '20% discount and VAT exemption on the senior citizen\'s own consumption.', legal_basis: 'RA 9994', active: 1 },
    { id: 4, category_id: 5, title: 'Funeral and burial services', percentage: 20, details: '20% discount and VAT exemption.', legal_basis: 'RA 9994', active: 1 },
    { id: 5, category_id: 4, title: 'Basic necessities and prime commodities', percentage: 5, details: 'Special discount subject to a weekly purchase cap set by DTI/DA.', legal_basis: 'RA 9994 and DTI-DA joint issuances', active: 1 },
    { id: 6, category_id: 4, title: 'Water and electricity', percentage: 5, details: 'Applies to a household meter in the senior citizen\'s name within consumption limits (100 kWh, 30 cubic meters).', legal_basis: 'RA 9994', active: 1 }
  ];

  for (const disc of discounts) {
    const ref = db.collection('discounts').doc(String(disc.id));
    const doc = await ref.get();
    if (!doc.exists) {
      await ref.set({ discount_id: disc.id, ...disc });
    }
  }
  console.log('[Seed] Discounts initialized.');

  // 5. Initial Broadcast Announcement
  const notifRef = db.collection('notifications').doc('1');
  const notifDoc = await notifRef.get();
  if (!notifDoc.exists) {
    await notifRef.set({
      notification_id: 1,
      senior_id: null,
      title: 'Welcome to Senior Benefits System',
      message: 'Explore active assistance programs, track your financial aid applications, and view statutory privileges.',
      created_at: now()
    });
  }

  console.log('Seeding completed successfully!');
  process.exit(0);
}

seed().catch(err => {
  console.error('[Seed Error]', err);
  process.exit(1);
});
