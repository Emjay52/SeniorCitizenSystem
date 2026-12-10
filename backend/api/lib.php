<?php
class ApiError extends Exception {}
function fail($msg, $code = 400) { throw new ApiError($msg, $code); }

$CFG = require (getenv('SENIOR_CONFIG') ?: __DIR__ . '/config.php');
date_default_timezone_set($CFG['timezone']);

function db() {
    static $pdo;
    global $CFG;
    if (!$pdo) {
        $pdo = new PDO($CFG['dsn'], $CFG['user'], $CFG['pass'], [
            PDO::ATTR_ERRMODE => PDO::ERRMODE_EXCEPTION,
            PDO::ATTR_DEFAULT_FETCH_MODE => PDO::FETCH_ASSOC,
            PDO::ATTR_EMULATE_PREPARES => false,
        ]);
    }
    return $pdo;
}
function q($sql, $p = []) { $s = db()->prepare($sql); $s->execute($p); return $s; }
function rows($sql, $p = []) { return q($sql, $p)->fetchAll(); }
function row($sql, $p = []) { return q($sql, $p)->fetch() ?: null; }
function val($sql, $p = []) { return q($sql, $p)->fetchColumn(); }
function now() { return date('Y-m-d H:i:s'); }
function today() { return date('Y-m-d'); }

function str($in, $key, $max = 255, $required = true) {
    $v = trim((string)(is_scalar($in[$key] ?? '') ? ($in[$key] ?? '') : ''));
    $label = str_replace('_', ' ', $key);
    if ($v === '' && $required) fail("Please enter $label.");
    if (mb_strlen($v) > $max) fail(ucfirst($label) . " is too long.");
    return $v;
}
function num($in, $key, $min = 0) {
    $v = $in[$key] ?? '';
    if (!is_numeric($v) || $v < $min || $v > 99999999) fail('Invalid ' . str_replace('_', ' ', $key) . '.');
    return $v + 0;
}
function dateval($in, $key) {
    $v = str($in, $key, 10);
    $d = DateTime::createFromFormat('Y-m-d', $v);
    if (!$d || $d->format('Y-m-d') !== $v) fail('Use YYYY-MM-DD for ' . str_replace('_', ' ', $key) . '.');
    return $v;
}
function choice($in, $key, $allowed) {
    $v = str($in, $key, 40);
    if (!in_array($v, $allowed, true)) fail('Invalid ' . str_replace('_', ' ', $key) . '.');
    return $v;
}
function password_rule($p) {
    if (strlen($p) < 8 || strlen($p) > 72 || !preg_match('/[A-Za-z]/', $p) || !preg_match('/\d/', $p))
        fail('Password needs 8 to 72 characters with letters and numbers.');
    return password_hash($p, PASSWORD_DEFAULT);
}
function log_action($who, $action, $details = '') {
    q('INSERT INTO activity_logs(account_id,action,details,created_at) VALUES(?,?,?,?)',
      [$who['account_id'], $action, mb_substr($details, 0, 500), now()]);
}
function notify($seniorId, $title, $message) {
    q('INSERT INTO notifications(senior_id,title,message,created_at) VALUES(?,?,?,?)', [$seniorId, $title, $message, now()]);
}
function tx(callable $fn) {
    db()->beginTransaction();
    try { $r = $fn(); db()->commit(); return $r; }
    catch (Throwable $e) { db()->rollBack(); throw $e; }
}
/** List item shape understood by the app. */
function item($id, $title, $subtitle, $badge = '', $data = []) {
    return ['id' => (int)$id, 'title' => (string)$title, 'subtitle' => (string)$subtitle, 'badge' => (string)$badge,
            'data' => (object)array_map(fn($v) => $v === null ? '' : (string)$v, $data)];
}
function items($rows, $id, callable $title, callable $sub, ?callable $badge = null) {
    return array_map(fn($r) => item($r[$id], $title($r), $sub($r), $badge ? $badge($r) : '', $r), $rows);
}
const SENIOR_SELECT = "SELECT s.senior_id, s.id_type, s.id_number, s.first_name, s.middle_name, s.last_name, s.birth_date,
  TIMESTAMPDIFF(YEAR,s.birth_date,CURDATE()) AS age, s.gender, s.address, s.barangay, s.contact_number, s.email,
  s.registration_date, s.account_status, s.verified_at FROM senior_citizens s";

function senior_fields($in) {
    $f = [
        'id_type' => str($in, 'id_type', 60, false) ?: 'OSCA Senior ID',
        'id_number' => str($in, 'id_number', 40),
        'first_name' => str($in, 'first_name', 60),
        'middle_name' => str($in, 'middle_name', 60, false),
        'last_name' => str($in, 'last_name', 60),
        'birth_date' => dateval($in, 'birth_date'),
        'gender' => choice($in, 'gender', ['Male', 'Female']),
        'address' => str($in, 'address'),
        'barangay' => str($in, 'barangay', 80),
        'contact_number' => str($in, 'contact_number', 20),
        'email' => str($in, 'email', 120, false) ?: null,
    ];
    if ((new DateTime($f['birth_date']))->diff(new DateTime(today()))->y < 60 || $f['birth_date'] > today())
        fail('The person must be at least 60 years old.');
    if (!preg_match('/^[0-9+\- ]{7,20}$/', $f['contact_number'])) fail('Invalid contact number.');
    if ($f['email'] && !filter_var($f['email'], FILTER_VALIDATE_EMAIL)) fail('Invalid email address.');
    return $f;
}
function generate_senior_id() {
    $year = date('Y');
    $maxId = (int)val('SELECT MAX(CAST(SUBSTRING_INDEX(id_number, "-", -1) AS UNSIGNED)) FROM senior_citizens WHERE id_number LIKE ?', ["SC-$year-%"]);
    $next = $maxId + 1;
    return sprintf('SC-%s-%06d', $year, $next);
}

function create_senior($in, $status) {
    $f = senior_fields($in);

    // Prevent duplicate registrations by name + birth date
    $dup = row('SELECT senior_id FROM senior_citizens WHERE first_name=? AND last_name=? AND birth_date=?',
               [$f['first_name'], $f['last_name'], $f['birth_date']]);
    if ($dup) fail('A senior citizen with this name and date of birth is already registered.', 409);

    if (!empty($f['contact_number'])) {
        $dupContact = row('SELECT senior_id FROM senior_citizens WHERE contact_number=?', [$f['contact_number']]);
        if ($dupContact) fail('This contact number is already registered to another senior citizen.', 409);
    }
    if (!empty($f['email'])) {
        $dupEmail = row('SELECT senior_id FROM senior_citizens WHERE email=?', [$f['email']]);
        if ($dupEmail) fail('This email address is already registered.', 409);
    }

    $f['id_number'] = generate_senior_id();
    $hash = password_rule((string)($in['password'] ?? ''));
    return tx(function () use ($f, $hash, $status) {
        $f += ['registration_date' => today(), 'account_status' => $status,
               'verified_at' => $status === 'ACTIVE' ? now() : null];
        q('INSERT INTO senior_citizens(' . implode(',', array_keys($f)) . ') VALUES(' .
          implode(',', array_fill(0, count($f), '?')) . ')', array_values($f));
        $id = (int)db()->lastInsertId();
        q("INSERT INTO accounts(role,username,email,full_name,password_hash,senior_id) VALUES('SENIOR',?,?,?,?,?)",
          [$f['id_number'], $f['email'], $f['first_name'] . ' ' . $f['last_name'], $hash, $id]);
        return $id;
    });
}
function apply_program($who, $seniorId, $programId) {
    return tx(function () use ($who, $seniorId, $programId) {
        $s = row(SENIOR_SELECT . ' WHERE s.senior_id=?', [$seniorId]) ?: fail('Senior citizen not found.', 404);
        if ($s['account_status'] !== 'ACTIVE') fail('Your account must be verified by an administrator before applying for assistance.');
        $p = row('SELECT * FROM programs WHERE program_id=?', [$programId]) ?: fail('Program not found.', 404);
        if ($p['status'] !== 'OPEN' || today() < $p['start_date'] || today() > $p['end_date'])
            fail('This program is not accepting applications.');
        if ($s['age'] < $p['min_age']) fail("Not eligible: minimum age is {$p['min_age']}.");

        $dup = row("SELECT application_id, status FROM applications WHERE senior_id=? AND program_id=?", [$seniorId, $programId]);
        if ($dup) {
            if (in_array($dup['status'], ['PENDING', 'UNDER_VERIFICATION'], true)) {
                fail('You already have an active application under review for this program.');
            }
            q("UPDATE applications SET status='PENDING', remarks='Re-applied by applicant', updated_at=? WHERE application_id=?", [now(), $dup['application_id']]);
            history($who, $dup['application_id'], 'PENDING', 'Re-applied by applicant');
            return $dup['application_id'];
        }

        q('INSERT INTO applications(senior_id,program_id,applied_at,updated_at) VALUES(?,?,?,?)',
          [$seniorId, $programId, now(), now()]);
        $id = (int)db()->lastInsertId();
        history($who, $id, 'PENDING', 'Application submitted');
        return $id;
    });
}
function history($who, $appId, $status, $remarks) {
    q('INSERT INTO application_history(application_id,status,remarks,account_id,created_at) VALUES(?,?,?,?,?)',
      [$appId, $status, $remarks, $who['account_id'], now()]);
}
