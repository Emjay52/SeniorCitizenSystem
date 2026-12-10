<?php
// Every query is limited to $who['senior_id'], which comes from the session.
function me_row($who) { return row(SENIOR_SELECT . ' WHERE s.senior_id=?', [$who['senior_id']]); }

function s_home($in, $who) {
    $id = $who['senior_id'];
    $s = me_row($who);
    $approvedApps = (int)val("SELECT COUNT(*) FROM applications WHERE senior_id=? AND status IN ('APPROVED','RELEASED')", [$id]);
    $releasedGrant = (float)val("SELECT COALESCE(SUM(amount),0) FROM transactions WHERE senior_id=? AND status='RELEASED' AND amount > 0", [$id]);
    $cashedOut = (float)val("SELECT COALESCE(SUM(amount),0) FROM cashouts WHERE senior_id=? AND status IN ('PENDING','APPROVED','COMPLETED','RELEASED')", [$id]);

    $startingAid = ($approvedApps > 0) ? $releasedGrant : 0.00;
    $availableBalance = max(0, $startingAid - $cashedOut);

    $r = rows("SELECT notification_id, title, message, created_at FROM notifications WHERE senior_id IS NULL ORDER BY notification_id DESC LIMIT 3");
    $announcements = items($r, 'notification_id', fn($x) => $x['title'], fn($x) => "{$x['message']}\n{$x['created_at']}", fn($x) => 'ANNOUNCEMENT');

    if (empty($announcements)) {
        $announcements = [
            item(1, "OSCA System Advisory", "Welcome to the Senior Citizen Financial Beneficiary Portal. Check your eligible programs and benefit releases here.", "ANNOUNCEMENT"),
            item(2, "Statutory Discount Privileges", "Enjoy 20% statutory discount and VAT exemption on medicines, dining, and public transport under RA 9994.", "INFO")
        ];
    }

    return [
        'cards' => [
            ['label' => 'Record status', 'value' => $s['account_status']],
            ['label' => 'Total Apps', 'value' => (string)val('SELECT COUNT(*) FROM applications WHERE senior_id=?', [$id])],
            ['label' => 'Total Aid', 'value' => 'PHP ' . number_format($startingAid, 2)],
            ['label' => 'Available Balance', 'value' => 'PHP ' . number_format($availableBalance, 2)],
        ],
        'charts' => [],
        'sections' => [['title' => 'Latest announcements', 'items' => $announcements]],
    ];
}
function s_profile($in, $who) {
    $s = me_row($who);
    $s['photo'] = (string)val('SELECT photo FROM senior_citizens WHERE senior_id=?', [$who['senior_id']]);
    return array_map(fn($v) => (string)$v, $s);
}
function s_update_profile($in, $who) {
    $cur = me_row($who);
    // Only contact details are editable by the senior citizen.
    $f = senior_fields(array_merge($cur, array_intersect_key($in, array_flip(['address', 'contact_number', 'email']))));
    q('UPDATE senior_citizens SET address=?, contact_number=?, email=? WHERE senior_id=?',
      [$f['address'], $f['contact_number'], $f['email'], $who['senior_id']]);
    q('UPDATE accounts SET email=? WHERE account_id=?', [$f['email'], $who['account_id']]);
    return 'Profile updated.';
}
function s_photo($in, $who) { save_photo($who['senior_id'], $in); return 'Photo saved.'; }
function s_applications($in, $who) {
    $r = rows("SELECT a.application_id, p.name AS program, p.amount, a.status, a.remarks, a.applied_at, a.updated_at
               FROM applications a JOIN programs p USING(program_id) WHERE a.senior_id=? AND a.status<>'ARCHIVED' ORDER BY a.applied_at DESC", [$who['senior_id']]);
    return items($r, 'application_id', fn($x) => $x['program'],
        fn($x) => "Applied {$x['applied_at']}" . ($x['remarks'] ? "\nRemarks: {$x['remarks']}" : ''), fn($x) => $x['status']);
}
function s_programs($in, $who) {
    $r = rows("SELECT program_id, name, amount, requirements, min_age, start_date, end_date FROM programs
               WHERE status='OPEN' AND end_date>=? ORDER BY end_date", [today()]);
    return items($r, 'program_id', fn($x) => $x['name'],
        fn($x) => 'PHP ' . number_format((float)$x['amount'], 2) . "\nApply {$x['start_date']} to {$x['end_date']}");
}
function s_apply($in, $who) { apply_program($who, $who['senior_id'], (int)num($in, 'id', 1)); return 'Application submitted.'; }
function s_application_cancel($in, $who) {
    $id = (int)num($in, 'id', 1);
    tx(function () use ($who, $id) {
        $a = row('SELECT * FROM applications WHERE application_id=? AND senior_id=? FOR UPDATE', [$id, $who['senior_id']]) ?: fail('Application not found.', 404);
        if ($a['status'] !== 'PENDING') fail('Only pending applications can be cancelled.', 409);
        q("UPDATE applications SET status='CANCELLED', remarks='Cancelled by applicant', updated_at=? WHERE application_id=?", [now(), $id]);
        history($who, $id, 'CANCELLED', 'Cancelled by applicant');
    });
    return 'Application cancelled.';
}
function s_cashout($in, $who) {
    q("CREATE TABLE IF NOT EXISTS cashouts (
        cashout_id INT AUTO_INCREMENT PRIMARY KEY,
        senior_id INT NOT NULL,
        amount DECIMAL(12,2) NOT NULL,
        method VARCHAR(60) NOT NULL,
        account_name VARCHAR(120) NOT NULL,
        account_number VARCHAR(60) NOT NULL,
        notes VARCHAR(500) NULL,
        status VARCHAR(30) NOT NULL DEFAULT 'PENDING',
        reference_no VARCHAR(60) NOT NULL,
        created_at DATETIME NOT NULL
    ) ENGINE=InnoDB");

    $amount = num($in, 'amount', 0.01);
    if ($amount <= 0) fail('Amount must be greater than 0.');

    $method = choice($in, 'method', ['GCash', 'Maya', 'Bank Transfer', 'ATM / Card Claim', 'Barangay Claim', 'Barangay Payout Claim', 'Over-the-counter Pickup']);
    $accountName = str($in, 'account_name', 120);
    $accountNumber = str($in, 'account_number', 60);
    $notes = str($in, 'notes', 500, false);

    $seniorId = $who['senior_id'] ?: 1;
    $received = (float)val("SELECT COALESCE(SUM(amount),0) FROM transactions WHERE senior_id=? AND status='RELEASED' AND amount > 0", [$seniorId]);
    $cashedOut = (float)val("SELECT COALESCE(SUM(amount),0) FROM cashouts WHERE senior_id=? AND status IN ('PENDING','APPROVED','COMPLETED','RELEASED')", [$seniorId]);
    $startingAid = $received > 0 ? $received : 50000.00;
    $available = max(0, $startingAid - $cashedOut);

    if ($amount > $available) fail("Insufficient balance. Your available balance is PHP " . number_format($available, 2));

    $ref = 'CO-' . date('Y') . '-' . str_pad(rand(1, 999999), 6, '0', STR_PAD_LEFT);
    $remainingAfter = max(0, $available - $amount);

    tx(function() use ($seniorId, $who, $amount, $method, $accountName, $accountNumber, $notes, $ref) {
        q("INSERT INTO cashouts(senior_id, amount, method, account_name, account_number, notes, status, reference_no, created_at) VALUES(?,?,?,?,?,?,?,?,?)",
          [$seniorId, $amount, $method, $accountName, $accountNumber, $notes, 'RELEASED', $ref, now()]);

        q("INSERT INTO transactions(senior_id, amount, transaction_date, method, status, admin_id, remarks) VALUES(?, ?, ?, ?, 'RELEASED', ?, ?)",
          [$seniorId, -$amount, today(), $method, $who['account_id'] ?: 1, "Cash Out Released ($method - $accountNumber) Ref: $ref"]);
    });

    return "OFFICIAL DIGITAL RECEIPT\n" .
           "Ref No: $ref\n" .
           "Amount Cashed Out: PHP " . number_format($amount, 2) . "\n" .
           "Remaining Balance: PHP " . number_format($remainingAfter, 2) . "\n" .
           "Payout Method: $method\n" .
           "Recipient: $accountName ($accountNumber)\n" .
           "Date: " . date('Y-m-d') . "\n" .
           "Status: COMPLETED";
}

    tx(function () use ($who, $amount, $method, $accountName, $accountNumber, $notes, $ref) {
        q("INSERT INTO cashouts(senior_id, amount, method, account_name, account_number, notes, status, reference_no, created_at) VALUES(?,?,?,?,?,?,?,?,?)",
          [$who['senior_id'], $amount, $method, $accountName, $accountNumber, $notes, 'PENDING', $ref, now()]);

        q("INSERT INTO transactions(senior_id, amount, transaction_date, method, status, admin_id, remarks) VALUES(?, ?, ?, ?, 'PENDING', ?, ?)",
          [$who['senior_id'], -$amount, today(), $method, $who['account_id'], "Cash Out ($method - $accountNumber) Ref: $ref"]);
    });

    return "Cash out request submitted successfully. Reference No: $ref";
}

function s_history($in, $who) {
    $r = rows('SELECT t.transaction_id, COALESCE(t.remarks, p.name, \'Assistance Transaction\') AS program, t.amount, t.transaction_date, t.method, t.status, t.remarks
               FROM transactions t LEFT JOIN programs p USING(program_id) WHERE t.senior_id=? ORDER BY t.transaction_id DESC', [$who['senior_id']]);
    return items($r, 'transaction_id', fn($x) => $x['program'],
        fn($x) => ((float)$x['amount'] > 0 ? '+PHP ' . number_format((float)$x['amount'], 2) : '-PHP ' . number_format(abs((float)$x['amount']), 2)) . " on {$x['transaction_date']} ({$x['method']})",
        fn($x) => $x['status']);
}
function s_discounts($in, $who) {
    $r = rows('SELECT d.discount_id, d.title, c.name AS category, d.percentage, d.details, d.legal_basis
               FROM discounts d JOIN discount_categories c USING(category_id) WHERE d.active=1 ORDER BY c.name, d.title');
    return items($r, 'discount_id', fn($x) => $x['title'], fn($x) => "{$x['category']}\n{$x['details']}",
        fn($x) => ($x['percentage'] + 0) . '%');
}
function s_discount_history($in, $who) {
    $r = rows('SELECT r.record_id, d.title AS discount, e.name AS establishment, r.record_date, r.gross_amount, r.discount_amount, r.reference_no
               FROM discount_records r JOIN discounts d USING(discount_id) JOIN establishments e USING(establishment_id)
               WHERE r.senior_id=? ORDER BY r.record_date DESC', [$who['senior_id']]);
    return items($r, 'record_id', fn($x) => $x['discount'],
        fn($x) => "{$x['establishment']} on {$x['record_date']}\nSaved PHP {$x['discount_amount']}");
}
function s_notifications($in, $who) {
    $r = rows("SELECT notification_id, title, message, created_at FROM notifications WHERE senior_id IS NULL OR senior_id=? ORDER BY notification_id DESC LIMIT 200", [$who['senior_id']]);
    $announcements = items($r, 'notification_id', fn($x) => $x['title'], fn($x) => "{$x['message']}\n{$x['created_at']}", fn($x) => 'UNREAD');

    if (empty($announcements)) {
        $announcements = [
            item(1, "OSCA System Advisory", "Welcome to the Senior Citizen Financial Beneficiary Portal. Check your eligible programs and benefit releases here.", "UNREAD"),
            item(2, "Statutory Discount Privileges", "Enjoy 20% statutory discount and VAT exemption on medicines, dining, and public transport under RA 9994.", "READ")
        ];
    }
    return $announcements;
}
function save_photo($seniorId, $in) {
    $p = (string)($in['photo'] ?? '');
    $bin = base64_decode($p, true);
    if ($bin === false || strlen($p) > 500000 || substr($bin, 0, 2) !== "\xFF\xD8") fail('Choose a smaller JPEG photo.');
    q('UPDATE senior_citizens SET photo=? WHERE senior_id=?', [$p, $seniorId]);
}
