<?php
// Every query is limited to $who['senior_id'], which comes from the session.
function me_row($who) { return row(SENIOR_SELECT . ' WHERE s.senior_id=?', [$who['senior_id']]); }

function s_home($in, $who) {
    $id = $who['senior_id'];
    $s = me_row($who);
    return [
        'cards' => [
            ['label' => 'Record status', 'value' => $s['account_status']],
            ['label' => 'My applications', 'value' => (string)val('SELECT COUNT(*) FROM applications WHERE senior_id=?', [$id])],
            ['label' => 'Total assistance received', 'value' => 'PHP ' . number_format((float)val(
                "SELECT COALESCE(SUM(amount),0) FROM transactions WHERE senior_id=? AND status='RELEASED'", [$id]), 2)],
        ],
        'charts' => [],
        'sections' => [['title' => 'Latest announcements', 'items' => array_slice(s_notifications($in, $who), 0, 5)]],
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
    $r = rows('SELECT a.application_id, p.name AS program, p.amount, a.status, a.remarks, a.applied_at, a.updated_at
               FROM applications a JOIN programs p USING(program_id) WHERE a.senior_id=? ORDER BY a.applied_at DESC', [$who['senior_id']]);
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
function s_history($in, $who) {
    $r = rows('SELECT t.transaction_id, p.name AS program, t.amount, t.transaction_date, t.method, t.status, t.remarks
               FROM transactions t JOIN programs p USING(program_id) WHERE t.senior_id=? ORDER BY t.transaction_id DESC', [$who['senior_id']]);
    return items($r, 'transaction_id', fn($x) => $x['program'],
        fn($x) => 'PHP ' . number_format((float)$x['amount'], 2) . " on {$x['transaction_date']} ({$x['method']})", fn($x) => $x['status']);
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
    $r = rows('SELECT notification_id, title, message, created_at FROM notifications
               WHERE senior_id IS NULL OR senior_id=? ORDER BY notification_id DESC LIMIT 200', [$who['senior_id']]);
    return items($r, 'notification_id', fn($x) => $x['title'], fn($x) => "{$x['message']}\n{$x['created_at']}");
}
function save_photo($seniorId, $in) {
    $p = (string)($in['photo'] ?? '');
    $bin = base64_decode($p, true);
    if ($bin === false || strlen($p) > 500000 || substr($bin, 0, 2) !== "\xFF\xD8") fail('Choose a smaller JPEG photo.');
    q('UPDATE senior_citizens SET photo=? WHERE senior_id=?', [$p, $seniorId]);
}
