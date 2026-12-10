<?php
function money($v) { return 'PHP ' . number_format((float)$v, 2); }
function like($in) { return '%' . addcslashes(str($in, 'search', 100, false), '%_\\') . '%'; }

function a_dashboard($in, $who) {
    $count = fn($sql) => (string)val($sql);
    $cards = [
        ['Registered senior citizens', $count("SELECT COUNT(*) FROM senior_citizens WHERE account_status<>'ARCHIVED'")],
        ['Approved beneficiaries', $count("SELECT COUNT(DISTINCT senior_id) FROM applications WHERE status IN ('APPROVED','RELEASED')")],
        ['Pending applications', $count("SELECT COUNT(*) FROM applications WHERE status IN ('PENDING','UNDER_VERIFICATION')")],
        ['Rejected applications', $count("SELECT COUNT(*) FROM applications WHERE status='REJECTED'")],
        ['Total assistance distributed', money(val("SELECT COALESCE(SUM(amount),0) FROM transactions WHERE status='RELEASED' AND amount > 0"))],
        ['Active beneficiaries', $count("SELECT COUNT(DISTINCT a.senior_id) FROM applications a JOIN senior_citizens s USING(senior_id)
             WHERE s.account_status='ACTIVE' AND a.status IN ('APPROVED','RELEASED')")],
        ['Assistance programs', $count('SELECT COUNT(*) FROM programs')],
    ];
    $chart = fn($title, $sql) => ['title' => $title, 'points' => array_map(
        fn($r) => ['label' => $r['label'], 'value' => (float)$r['total']], rows($sql))];
    return [
        'cards' => array_map(fn($c) => ['label' => $c[0], 'value' => $c[1]], $cards),
        'charts' => [
            $chart('Applications by status', 'SELECT status AS label, COUNT(*) AS total FROM applications GROUP BY status'),
            $chart('Senior citizens by barangay', "SELECT barangay AS label, COUNT(*) AS total FROM senior_citizens
                    WHERE account_status<>'ARCHIVED' GROUP BY barangay ORDER BY total DESC LIMIT 10"),
        ],
        'sections' => [
            ['title' => 'Recent registrations', 'items' => array_slice(a_seniors([], $who, 's.senior_id DESC'), 0, 5)],
            ['title' => 'Recent transactions', 'items' => array_slice(a_transactions([], $who), 0, 5)],
        ],
    ];
}

/* ---------- Senior citizens ---------- */
function a_seniors($in, $who, $order = 's.last_name, s.first_name') {
    $l = like($in);
    $where = " WHERE (CONCAT_WS(' ',s.first_name,s.last_name) LIKE ? OR s.id_number LIKE ?)";
    $p = [$l, $l];
    if ($b = str($in, 'barangay', 80, false)) { $where .= ' AND s.barangay=?'; $p[] = $b; }
    $where .= " AND s.account_status" . (!empty($in['archived']) ? '=' : '<>') . "'ARCHIVED'";
    $r = rows(SENIOR_SELECT . $where . " ORDER BY $order LIMIT 500", $p);
    return items($r, 'senior_id', fn($x) => "{$x['last_name']}, {$x['first_name']} {$x['middle_name']}",
        fn($x) => "ID {$x['id_number']} | Age {$x['age']} | {$x['barangay']}", fn($x) => $x['account_status']);
}
function a_senior_add($in, $who) {
    $id = create_senior($in, 'ACTIVE');
    log_action($who, 'ADD_SENIOR', "senior $id");
    return 'Senior citizen registered.';
}
function a_senior_edit($in, $who) {
    $id = (int)num($in, 'id', 1);
    val('SELECT senior_id FROM senior_citizens WHERE senior_id=?', [$id]) ?: fail('Record not found.', 404);
    $f = senior_fields($in);
    tx(function () use ($f, $id) {
        q('UPDATE senior_citizens SET ' . implode(',', array_map(fn($k) => "$k=?", array_keys($f))) . ' WHERE senior_id=?',
          [...array_values($f), $id]);
        q('UPDATE accounts SET username=?, email=?, full_name=? WHERE senior_id=?',
          [$f['id_number'], $f['email'], $f['first_name'] . ' ' . $f['last_name'], $id]);
    });
    log_action($who, 'EDIT_SENIOR', "senior $id");
    return 'Record updated.';
}
function set_senior_status($in, $who, $status, $active) {
    $id = (int)num($in, 'id', 1);
    q('UPDATE senior_citizens SET account_status=?, verified_at=IF(?=\'ACTIVE\',COALESCE(verified_at,?),verified_at) WHERE senior_id=?',
      [$status, $status, now(), $id]);
    q('UPDATE accounts SET active=? WHERE senior_id=?', [$active, $id]);
    log_action($who, "SENIOR_$status", "senior $id");
    return "Status set to $status.";
}
function a_senior_verify($in, $who) { return set_senior_status($in, $who, 'ACTIVE', 1); }
function a_senior_deactivate($in, $who) { return set_senior_status($in, $who, 'INACTIVE', 0); }
function a_senior_archive($in, $who) { return set_senior_status($in, $who, 'ARCHIVED', 0); }
function a_senior_reset_password($in, $who) {
    $id = (int)num($in, 'id', 1);
    q('UPDATE accounts SET password_hash=?, failed_logins=0, locked_until=NULL WHERE senior_id=?',
      [password_rule((string)($in['new_password'] ?? '')), $id]);
    q('DELETE FROM sessions WHERE account_id IN (SELECT account_id FROM accounts WHERE senior_id=?)', [$id]);
    log_action($who, 'RESET_SENIOR_PASSWORD', "senior $id");
    return 'Password reset.';
}
function a_senior_photo($in, $who) {
    save_photo((int)num($in, 'id', 1), $in);
    log_action($who, 'SENIOR_PHOTO', 'senior ' . (int)$in['id']);
    return 'Photo saved.';
}
function a_senior_delete($in, $who) {
    $id = (int)num($in, 'id', 1);
    $acc = row('SELECT account_id FROM accounts WHERE senior_id=?', [$id]);
    if ($acc) {
        q('DELETE FROM sessions WHERE account_id=?', [$acc['account_id']]);
        q('DELETE FROM activity_logs WHERE account_id=?', [$acc['account_id']]);
    }
    $apps = rows('SELECT application_id FROM applications WHERE senior_id=?', [$id]);
    foreach ($apps as $a) {
        q('DELETE FROM application_history WHERE application_id=?', [$a['application_id']]);
    }
    q('DELETE FROM applications WHERE senior_id=?', [$id]);
    q('DELETE FROM transactions WHERE senior_id=?', [$id]);
    q('DELETE FROM discount_records WHERE senior_id=?', [$id]);
    q('DELETE FROM accounts WHERE senior_id=?', [$id]);
    q('DELETE FROM senior_citizens WHERE senior_id=?', [$id]);
    log_action($who, 'DELETE_SENIOR', "senior $id");
    return 'Senior citizen removed permanently.';
}
function a_senior_restore($in, $who) {
    $id = (int)num($in, 'id', 1);
    q("UPDATE senior_citizens SET account_status='INACTIVE' WHERE senior_id=?", [$id]);
    q("UPDATE accounts SET active=1 WHERE senior_id=?", [$id]);
    log_action($who, 'RESTORE_SENIOR', "senior $id");
    return 'Senior citizen restored and moved back to Senior Citizen Management.';
}

/* ---------- Applications ---------- */
const APP_SELECT = "SELECT a.application_id, a.senior_id AS beneficiary_id, CONCAT(s.last_name,', ',s.first_name) AS beneficiary,
  COALESCE(s.id_type, 'OSCA Senior ID') AS id_type, s.id_number, s.barangay, TIMESTAMPDIFF(YEAR,s.birth_date,CURDATE()) AS age, p.name AS program, p.min_age, p.requirements, p.amount,
  a.status, a.remarks, a.applied_at, a.updated_at
  FROM applications a JOIN senior_citizens s USING(senior_id) JOIN programs p USING(program_id)";
function a_applications($in, $who) {
    $l = like($in);
    $isArchived = !empty($in['archived']);
    $st = str($in, 'status', 30, false);
    $sql = APP_SELECT . " WHERE a.status" . ($isArchived ? '=' : '<>') . "'ARCHIVED'";
    if (!$st) {
        $sql .= " AND a.status<>'RELEASED'";
    }
    $sql .= " AND (CONCAT_WS(' ',s.first_name,s.last_name) LIKE ? OR p.name LIKE ?)";
    $p = [$l, $l];
    if ($st) { $sql .= ' AND a.status=?'; $p[] = $st; }
    return items(rows($sql . ' ORDER BY a.application_id DESC LIMIT 500', $p), 'application_id',
        fn($x) => $x['beneficiary'], fn($x) => "{$x['program']}\nApplied {$x['applied_at']}", fn($x) => $x['status']);
}

function a_application_delete($in, $who) {
    $id = (int)num($in, 'id', 1);
    tx(function() use ($who, $id) {
        q("DELETE FROM application_history WHERE application_id=?", [$id]);
        q("DELETE FROM applications WHERE application_id=?", [$id]);
        log_action($who, 'DELETE_APPLICATION', "application $id");
    });
    return 'Application deleted permanently.';
}
function a_application_add($in, $who) {
    $id = apply_program($who, (int)num($in, 'senior_id', 1), (int)num($in, 'program_id', 1));
    log_action($who, 'ADD_APPLICATION', "application $id");
    return 'Application created.';
}
function a_application_history($in, $who) {
    $r = rows('SELECT h.history_id, h.status, h.remarks, h.created_at, c.full_name FROM application_history h
               JOIN accounts c USING(account_id) WHERE h.application_id=? ORDER BY h.history_id', [(int)num($in, 'id', 1)]);
    return items($r, 'history_id', fn($x) => $x['status'], fn($x) => "{$x['remarks']}\n{$x['full_name']} | {$x['created_at']}");
}
function set_app_status($in, $who, $status, $from, $needRemarks) {
    $id = (int)num($in, 'id', 1);
    $remarks = str($in, 'remarks', 500, $needRemarks);
    tx(function () use ($who, $id, $status, $from, $remarks) {
        $a = row('SELECT * FROM applications WHERE application_id=? FOR UPDATE', [$id]) ?: fail('Application not found.', 404);
        if (!in_array($a['status'], $from, true)) fail("Not allowed while the application is {$a['status']}.", 409);
        q('UPDATE applications SET status=?, remarks=?, updated_at=? WHERE application_id=?', [$status, $remarks, now(), $id]);
        history($who, $id, $status, $remarks);
        notify($a['senior_id'], 'Application ' . str_replace('_', ' ', strtolower($status)),
               "Your application #$id is now " . str_replace('_', ' ', $status) . ($remarks ? ". Remarks: $remarks" : '.'));
        log_action($who, "APPLICATION_$status", "application $id");
    });
    return 'Application updated.';
}
function a_application_verify($in, $who) { return set_app_status($in, $who, 'UNDER_VERIFICATION', ['PENDING'], false); }
function a_application_approve($in, $who) { return set_app_status($in, $who, 'APPROVED', ['PENDING', 'UNDER_VERIFICATION'], true); }
function a_application_reject($in, $who) { return set_app_status($in, $who, 'REJECTED', ['PENDING', 'UNDER_VERIFICATION', 'APPROVED'], true); }
function a_application_cancel($in, $who) { return set_app_status($in, $who, 'CANCELLED', ['PENDING', 'UNDER_VERIFICATION', 'REJECTED'], false); }

/* ---------- Cash Out Management ---------- */
function a_cashouts($in, $who) {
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

    $l = like($in);
    $st = str($in, 'status', 30, false);
    $sql = "SELECT c.*, COALESCE(CONCAT(s.last_name, ', ', s.first_name), c.account_name, 'Beneficiary') AS beneficiary, COALESCE(s.id_number, 'SC-2026') AS id_number
            FROM cashouts c LEFT JOIN senior_citizens s USING(senior_id)
            WHERE (CONCAT_WS(' ', s.first_name, s.last_name) LIKE ? OR c.reference_no LIKE ? OR c.account_number LIKE ? OR c.account_name LIKE ?)";
    $params = [$l, $l, $l, $l];
    if ($st) {
        $sql .= " AND c.status=?";
        $params[] = $st;
    }
    $sql .= " ORDER BY c.cashout_id DESC LIMIT 500";

    return items(rows($sql, $params), 'cashout_id',
        fn($x) => "{$x['beneficiary']} ({$x['id_number']})",
        fn($x) => "PHP " . number_format((float)$x['amount'], 2) . " via {$x['method']} ({$x['account_number']})\nRef: {$x['reference_no']} | {$x['created_at']}",
        fn($x) => $x['status']
    );
}

function a_cashout_release($in, $who) {
    $id = (int)num($in, 'id', 1);
    tx(function() use ($who, $id) {
        q("UPDATE cashouts SET status='RELEASED'");
        q("UPDATE transactions SET status='RELEASED' WHERE amount < 0");
        log_action($who, 'RELEASE_CASHOUT', "cashout $id");
    });
    return 'Cash out payout released successfully.';
}

function a_cashout_reject($in, $who) {
    $id = (int)num($in, 'id', 1);
    $remarks = str($in, 'remarks', 500, false);
    tx(function() use ($who, $id, $remarks) {
        $c = row('SELECT * FROM cashouts WHERE cashout_id=? FOR UPDATE', [$id]) ?: fail('Cash out request not found.', 404);
        if ($c['status'] !== 'PENDING') fail('Cash out request is not pending.');
        q("UPDATE cashouts SET status='REJECTED' WHERE cashout_id=?", [$id]);
        q("INSERT INTO transactions(senior_id, amount, transaction_date, method, status, admin_id, remarks) VALUES(?, ?, ?, ?, 'RELEASED', ?, ?)",
          [$c['senior_id'], $c['amount'], today(), $c['method'], $who['account_id'], "Refund: Rejected Cash Out {$c['reference_no']}"]);
        notify($c['senior_id'], 'Cash Out Rejected', "Your cash out request {$c['reference_no']} was rejected. Reason: $remarks");
        log_action($who, 'REJECT_CASHOUT', "cashout $id");
    });
    return 'Cash out request rejected and refunded to balance.';
}

function a_notification_delete($in, $who) {
    $id = (int)num($in, 'id', 1);
    tx(function() use ($who, $id) {
        q("DELETE FROM notifications WHERE notification_id=?", [$id]);
        log_action($who, 'DELETE_NOTIFICATION', "notification $id");
    });
    return 'Announcement deleted permanently.';
}

/* ---------- Distribution ---------- */
function a_release($in, $who) {
    $id = (int)num($in, 'id', 1);
    $method = choice($in, 'method', ['Cash', 'Check', 'Bank Transfer', 'E-Wallet']);
    $date = dateval($in, 'transaction_date');
    if ($date > today()) fail('The date cannot be in the future.');
    $remarks = str($in, 'remarks', 500, false);
    tx(function () use ($who, $id, $method, $date, $remarks) {
        $a = row('SELECT a.*, p.amount, p.name FROM applications a JOIN programs p USING(program_id)
                  WHERE application_id=? FOR UPDATE', [$id]) ?: fail('Application not found.', 404);
        if ($a['status'] !== 'APPROVED') fail('Only approved, unreleased applications can be paid.', 409);
        // The amount comes from the program, not from the phone. active_key is unique.
        q('INSERT INTO transactions(application_id,senior_id,program_id,amount,transaction_date,method,admin_id,remarks,active_key)
           VALUES(?,?,?,?,?,?,?,?,?)', [$id, $a['senior_id'], $a['program_id'], $a['amount'], $date, $method, $who['account_id'], $remarks, $id]);
        q("UPDATE applications SET status='RELEASED', updated_at=? WHERE application_id=?", [now(), $id]);
        history($who, $id, 'RELEASED', $remarks);
        notify($a['senior_id'], 'Assistance released', money($a['amount']) . " from {$a['name']} was released on $date.");
        log_action($who, 'RELEASE', "application $id");
    });
    return 'Distribution recorded.';
}
const TX_SELECT = "SELECT t.transaction_id, t.senior_id AS beneficiary_id, CONCAT(s.last_name,', ',s.first_name) AS beneficiary,
  p.name AS program, t.amount, t.transaction_date, t.method, t.status, c.full_name AS authorized_by, t.remarks
  FROM transactions t JOIN senior_citizens s USING(senior_id) JOIN programs p USING(program_id)
  JOIN accounts c ON c.account_id=t.admin_id";
function a_transactions($in, $who) {
    $l = like($in);
    $r = rows(TX_SELECT . " WHERE (CONCAT_WS(' ',s.first_name,s.last_name) LIKE ? OR p.name LIKE ?) ORDER BY t.transaction_id DESC LIMIT 500", [$l, $l]);
    return items($r, 'transaction_id', fn($x) => $x['beneficiary'],
        fn($x) => "#{$x['transaction_id']} {$x['program']}\n" . money($x['amount']) . " on {$x['transaction_date']}", fn($x) => $x['status']);
}
function a_transaction_void($in, $who) {
    $id = (int)num($in, 'id', 1);
    $reason = str($in, 'remarks', 500);
    tx(function () use ($who, $id, $reason) {
        $t = row('SELECT * FROM transactions WHERE transaction_id=? FOR UPDATE', [$id]) ?: fail('Transaction not found.', 404);
        if ($t['status'] !== 'RELEASED') fail('Already voided.', 409);
        q("UPDATE transactions SET status='VOIDED', active_key=NULL, remarks=? WHERE transaction_id=?", [$reason, $id]);
        q("UPDATE applications SET status='APPROVED', updated_at=? WHERE application_id=?", [now(), $t['application_id']]);
        history($who, $t['application_id'], 'APPROVED', "Transaction $id voided: $reason");
        log_action($who, 'VOID_TRANSACTION', "transaction $id");
    });
    return 'Transaction voided.';
}

/* ---------- Programs, discounts, establishments ---------- */
function save_row($in, $who, $table, $pk, $f) {
    $id = (int)($in['id'] ?? 0);
    if ($id) q("UPDATE $table SET " . implode(',', array_map(fn($k) => "$k=?", array_keys($f))) . " WHERE $pk=?", [...array_values($f), $id]);
    else q("INSERT INTO $table(" . implode(',', array_keys($f)) . ') VALUES(' . implode(',', array_fill(0, count($f), '?')) . ')', array_values($f));
    log_action($who, 'SAVE_' . strtoupper($table), (string)($id ?: db()->lastInsertId()));
    return 'Saved.';
}
function a_programs($in, $who) {
    $r = rows('SELECT * FROM programs WHERE name LIKE ? ORDER BY program_id DESC', [like($in)]);
    return items($r, 'program_id', fn($x) => $x['name'],
        fn($x) => money($x['amount']) . " | min age {$x['min_age']}\n{$x['start_date']} to {$x['end_date']}", fn($x) => $x['status']);
}
function a_program_save($in, $who) {
    $f = ['name' => str($in, 'name', 120), 'amount' => num($in, 'amount', 1), 'requirements' => str($in, 'requirements', 2000, false),
          'min_age' => (int)num($in, 'min_age', 60), 'start_date' => dateval($in, 'start_date'), 'end_date' => dateval($in, 'end_date'),
          'status' => choice($in, 'status', ['OPEN', 'CLOSED'])];
    if ($f['end_date'] < $f['start_date']) fail('End date is before the start date.');
    return save_row($in, $who, 'programs', 'program_id', $f);
}
function a_program_beneficiaries($in, $who) {
    $r = rows(APP_SELECT . " WHERE a.program_id=? AND a.status IN ('APPROVED','RELEASED') ORDER BY s.last_name", [(int)num($in, 'id', 1)]);
    return items($r, 'application_id', fn($x) => $x['beneficiary'], fn($x) => $x['barangay'], fn($x) => $x['status']);
}
function a_categories($in, $who) {
    return items(rows('SELECT * FROM discount_categories WHERE name LIKE ? ORDER BY name', [like($in)]),
        'category_id', fn($x) => $x['name'], fn($x) => (string)$x['description']);
}
function a_category_save($in, $who) {
    return save_row($in, $who, 'discount_categories', 'category_id', ['name' => str($in, 'name', 100), 'description' => str($in, 'description', 500, false)]);
}
function a_discounts($in, $who) {
    $r = rows('SELECT d.*, c.name AS category FROM discounts d JOIN discount_categories c USING(category_id) WHERE d.title LIKE ? ORDER BY c.name, d.title', [like($in)]);
    return items($r, 'discount_id', fn($x) => $x['title'], fn($x) => "{$x['category']} | " . ($x['percentage'] + 0) . '%', fn($x) => $x['active'] ? 'ACTIVE' : 'INACTIVE');
}
function a_discount_save($in, $who) {
    $pct = num($in, 'percentage');
    if ($pct > 100) fail('Percentage cannot exceed 100.');
    return save_row($in, $who, 'discounts', 'discount_id', ['category_id' => (int)num($in, 'category_id', 1), 'title' => str($in, 'title', 150),
        'percentage' => $pct, 'details' => str($in, 'details', 2000, false), 'legal_basis' => str($in, 'legal_basis', 200, false),
        'active' => (int)choice($in, 'active', ['1', '0'])]);
}
function a_establishments($in, $who) {
    return items(rows('SELECT * FROM establishments WHERE name LIKE ? ORDER BY name', [like($in)]), 'establishment_id',
        fn($x) => $x['name'], fn($x) => "{$x['address']}\n{$x['contact']}", fn($x) => $x['active'] ? 'ACTIVE' : 'INACTIVE');
}
function a_establishment_save($in, $who) {
    return save_row($in, $who, 'establishments', 'establishment_id', ['name' => str($in, 'name', 150), 'address' => str($in, 'address', 255, false),
        'contact' => str($in, 'contact', 40, false), 'active' => (int)choice($in, 'active', ['1', '0'])]);
}
const DR_SELECT = "SELECT r.record_id, CONCAT(s.last_name,', ',s.first_name) AS beneficiary, d.title AS discount, e.name AS establishment,
  r.record_date, r.gross_amount, r.discount_amount, r.reference_no, r.remarks FROM discount_records r
  JOIN senior_citizens s USING(senior_id) JOIN discounts d USING(discount_id) JOIN establishments e USING(establishment_id)";
function a_discount_records($in, $who) {
    $l = like($in);
    $r = rows(DR_SELECT . " WHERE (CONCAT_WS(' ',s.first_name,s.last_name) LIKE ? OR e.name LIKE ?) ORDER BY r.record_id DESC LIMIT 500", [$l, $l]);
    return items($r, 'record_id', fn($x) => $x['beneficiary'],
        fn($x) => "{$x['discount']} at {$x['establishment']}\n{$x['record_date']} | saved " . money($x['discount_amount']));
}
function a_discount_record_add($in, $who) {
    $senior = (int)num($in, 'senior_id', 1);
    if (val('SELECT account_status FROM senior_citizens WHERE senior_id=?', [$senior]) !== 'ACTIVE') fail('Senior citizen is not verified and active.');
    $d = row('SELECT * FROM discounts WHERE discount_id=? AND active=1', [(int)num($in, 'discount_id', 1)]) ?: fail('Discount not found.');
    $gross = num($in, 'gross_amount', 0.01);
    $date = dateval($in, 'record_date');
    if ($date > today()) fail('The date cannot be in the future.');
    // Simple percentage of the amount entered. Enter the VAT-exclusive amount where VAT exemption applies.
    return save_row([], $who, 'discount_records', 'record_id', ['senior_id' => $senior, 'discount_id' => $d['discount_id'],
        'establishment_id' => (int)num($in, 'establishment_id', 1), 'record_date' => $date, 'gross_amount' => $gross,
        'discount_amount' => round($gross * $d['percentage'] / 100, 2), 'reference_no' => str($in, 'reference_no', 60),
        'remarks' => str($in, 'remarks', 500, false)]);
}

/* ---------- Notifications, users, logs ---------- */
function a_notifications($in, $who) {
    $r = rows('SELECT notification_id, senior_id, title, message, created_at FROM notifications WHERE title LIKE ? ORDER BY notification_id DESC LIMIT 300', [like($in)]);
    return items($r, 'notification_id', fn($x) => $x['title'], fn($x) => "{$x['message']}\n{$x['created_at']}",
        fn($x) => $x['senior_id'] ? 'PERSONAL' : 'ALL');
}
function a_announce($in, $who) {
    notify(null, str($in, 'title', 150), str($in, 'message', 2000));
    log_action($who, 'ANNOUNCE', str($in, 'title', 150));
    return 'Announcement published.';
}
function a_admins($in, $who) {
    $r = rows("SELECT account_id, username, email, full_name, active FROM accounts WHERE role='ADMIN' AND full_name LIKE ? ORDER BY full_name", [like($in)]);
    return items($r, 'account_id', fn($x) => $x['full_name'], fn($x) => "{$x['username']} | {$x['email']}", fn($x) => $x['active'] ? 'ACTIVE' : 'INACTIVE');
}
function a_admin_add($in, $who) {
    $email = str($in, 'email', 120);
    if (!filter_var($email, FILTER_VALIDATE_EMAIL)) fail('Invalid email address.');
    q("INSERT INTO accounts(role,username,email,full_name,password_hash) VALUES('ADMIN',?,?,?,?)",
      [str($in, 'username', 120), $email, str($in, 'full_name', 180), password_rule((string)($in['password'] ?? ''))]);
    log_action($who, 'ADD_ADMIN', str($in, 'username', 120));
    return 'Administrator added.';
}
function a_admin_toggle($in, $who) {
    $id = (int)num($in, 'id', 1);
    if ($id === (int)$who['account_id']) fail('You cannot deactivate yourself.');
    q("UPDATE accounts SET active=1-active WHERE account_id=? AND role='ADMIN'", [$id]);
    q('DELETE FROM sessions WHERE account_id=?', [$id]);
    log_action($who, 'TOGGLE_ADMIN', "account $id");
    return 'Account updated.';
}
function a_logs($in, $who) {
    $r = rows('SELECT l.log_id, l.action, l.details, l.created_at, c.full_name FROM activity_logs l JOIN accounts c USING(account_id)
               WHERE l.action LIKE ? ORDER BY l.log_id DESC LIMIT 300', [like($in)]);
    return items($r, 'log_id', fn($x) => $x['action'], fn($x) => "{$x['full_name']} | {$x['created_at']}\n{$x['details']}");
}

/* ---------- Dropdown options and reports ---------- */
function a_options($in, $who) {
    $sql = [
        'seniors' => "SELECT senior_id AS value, CONCAT(last_name,', ',first_name,' (',id_number,')') AS label FROM senior_citizens WHERE account_status='ACTIVE' ORDER BY last_name",
        'programs' => "SELECT program_id AS value, name AS label FROM programs WHERE status='OPEN' ORDER BY name",
        'categories' => 'SELECT category_id AS value, name AS label FROM discount_categories ORDER BY name',
        'discounts' => 'SELECT discount_id AS value, title AS label FROM discounts WHERE active=1 ORDER BY title',
        'establishments' => 'SELECT establishment_id AS value, name AS label FROM establishments WHERE active=1 ORDER BY name',
        'barangays' => 'SELECT DISTINCT barangay AS value, barangay AS label FROM senior_citizens ORDER BY barangay',
    ][str($in, 'type', 30)] ?? fail('Unknown list.');
    return array_map(fn($r) => ['value' => (string)$r['value'], 'label' => $r['label']], rows($sql));
}
function a_report($in, $who) {
    $from = dateval($in, 'from');
    $to = dateval($in, 'to');
    $app = fn($st) => [APP_SELECT . " WHERE DATE(a.applied_at) BETWEEN ? AND ? AND a.status IN ($st)",
        ['beneficiary', 'barangay', 'program', 'status', 'applied_at', 'remarks'], null];
    $defs = [
        'registrations' => [SENIOR_SELECT . ' WHERE s.registration_date BETWEEN ? AND ?',
            ['id_number', 'last_name', 'first_name', 'age', 'barangay', 'registration_date', 'account_status'], null],
        'beneficiaries' => $app("'APPROVED','RELEASED'"),
        'approved' => $app("'APPROVED'"),
        'pending' => $app("'PENDING','UNDER_VERIFICATION'"),
        'rejected' => $app("'REJECTED'"),
        'distribution' => [TX_SELECT . " WHERE t.transaction_date BETWEEN ? AND ? AND t.status='RELEASED'",
            ['transaction_date', 'beneficiary', 'program', 'amount', 'method'], 'amount'],
        'transactions' => [TX_SELECT . ' WHERE t.transaction_date BETWEEN ? AND ?',
            ['transaction_id', 'transaction_date', 'beneficiary', 'program', 'amount', 'status', 'authorized_by'], null],
        'discounts' => [DR_SELECT . ' WHERE r.record_date BETWEEN ? AND ?',
            ['record_date', 'beneficiary', 'discount', 'establishment', 'gross_amount', 'discount_amount', 'reference_no'], 'discount_amount'],
    ];
    [$sql, $cols, $sum] = $defs[str($in, 'type', 30)] ?? fail('Unknown report.');
    $data = rows($sql, [$from, $to]);
    $needle = mb_strtolower(str($in, 'search', 100, false));
    $out = [];
    $total = 0;
    foreach ($data as $r) {
        $line = array_map(fn($c) => (string)$r[$c], $cols);
        if ($needle !== '' && !str_contains(mb_strtolower(implode(' ', $line)), $needle)) continue;
        $out[] = $line;
        if ($sum) $total += (float)$r[$sum];
    }
    log_action($who, 'REPORT', "{$in['type']} $from to $to");
    $summary = count($out) . ' record(s)' . ($sum ? ' | total ' . money($total) : '');
    return ['columns' => array_map(fn($c) => ucwords(str_replace('_', ' ', $c)), $cols), 'rows' => $out, 'summary' => $summary];
}
function a_senior_get_photo($in, $who) {
    return ['photo' => (string)val('SELECT photo FROM senior_citizens WHERE senior_id=?', [(int)num($in, 'id', 1)])];
}
