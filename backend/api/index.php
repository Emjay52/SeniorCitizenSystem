<?php
header('Content-Type: application/json; charset=utf-8');
header('X-Content-Type-Options: nosniff');
header('Cache-Control: no-store');

function reply($code, $ok, $message, $data = null) {
    http_response_code($code);
    echo json_encode(['ok' => $ok, 'message' => $message, 'data' => $data], JSON_UNESCAPED_UNICODE);
    exit;
}

try {
    require __DIR__ . '/lib.php';
    require __DIR__ . '/admin.php';
    require __DIR__ . '/senior.php';
    if ($CFG['require_https'] && (empty($_SERVER['HTTPS']) || $_SERVER['HTTPS'] === 'off')) fail('HTTPS is required.', 403);
    if (($_SERVER['REQUEST_METHOD'] ?? '') !== 'POST') fail('POST required.', 405);
    $raw = file_get_contents('php://input', false, null, 0, 600000);
    $in = json_decode($raw ?: '{}', true);
    if (!is_array($in)) fail('Invalid request.');
    $route = (string)($_GET['route'] ?? '');

    $public = ['login' => 'p_login', 'register' => 'p_register', 'forgot' => 'p_forgot', 'reset' => 'p_reset'];
    if (isset($public[$route])) reply(200, true, 'OK', $public[$route]($in));

    // Everything below needs a valid, unexpired session.
    $header = $_SERVER['HTTP_AUTHORIZATION'] ?? $_SERVER['REDIRECT_HTTP_AUTHORIZATION'] ?? '';
    if (!preg_match('/^Bearer ([a-f0-9]{64})$/', $header, $m)) fail('Please log in.', 401);
    $th = hash('sha256', $m[1]);
    $who = row('SELECT a.*, s.created_at FROM sessions s JOIN accounts a USING(account_id)
                WHERE s.token_hash=? AND s.expires_at>? AND a.active=1', [$th, now()]);
    if (!$who || strtotime($who['created_at']) + $CFG['session_max_hours'] * 3600 < time())
        fail('Your session expired. Please log in again.', 401);
    q('UPDATE sessions SET expires_at=? WHERE token_hash=?', [date('Y-m-d H:i:s', time() + $CFG['session_minutes'] * 60), $th]);

    if ($route === 'logout') { q('DELETE FROM sessions WHERE token_hash=?', [$th]); reply(200, true, 'Logged out.'); }
    if ($route === 'password') {
        if (!password_verify((string)($in['current_password'] ?? ''), $who['password_hash'])) fail('Current password is wrong.');
        q('UPDATE accounts SET password_hash=? WHERE account_id=?', [password_rule((string)($in['new_password'] ?? '')), $who['account_id']]);
        q('DELETE FROM sessions WHERE account_id=? AND token_hash<>?', [$who['account_id'], $th]);
        reply(200, true, 'Password changed.');
    }

    if ($route === 'admin/cashouts') { reply(200, true, 'OK', a_cashouts($in, $who)); }
    if ($route === 'admin/cashout_release') { reply(200, true, a_cashout_release($in, $who)); }
    if ($route === 'admin/cashout_reject') { reply(200, true, a_cashout_reject($in, $who)); }

    if ($route === 'me/cashout' || $route === 'cashout' || $route === 'cash_out') {
        reply(200, true, 'OK', s_cashout($in, $who));
    }

    if ($route === 'admin/application_delete' || $route === 'application_delete') {
        reply(200, true, 'OK', a_application_delete($in, $who));
    }

    // Role-based routing: the role comes from the database, never from the request.
    [$prefix, $name] = array_pad(explode('/', $route, 2), 2, '');
    $need = ['admin' => 'ADMIN', 'me' => 'SENIOR'][$prefix] ?? fail('Unknown route.', 404);
    if ($who['role'] !== $need && $prefix !== 'me') fail('You are not allowed to do that.', 403);
    $fn = ($prefix === 'admin' ? 'a_' : 's_') . preg_replace('/[^a-z_]/', '', $name);
    if (!function_exists($fn)) fail('Unknown route.', 404);
    $result = $fn($in, $who);
    if (is_string($result)) reply(200, true, $result);
    reply(200, true, 'OK', $result);
} catch (ApiError $e) {
    reply($e->getCode(), false, $e->getMessage());
} catch (PDOException $e) {
    if ($e->getCode() === '23000') reply(409, false, 'That record already exists or is linked to other records.');
    error_log((string)$e);
    reply(500, false, 'Database error. Please try again.');
} catch (Throwable $e) {
    error_log((string)$e);
    reply(500, false, 'Server error. Please try again.');
}

function new_session($a) {
    global $CFG;
    $token = bin2hex(random_bytes(32));
    q('DELETE FROM sessions WHERE expires_at<?', [now()]);
    q('INSERT INTO sessions(token_hash,account_id,created_at,expires_at) VALUES(?,?,?,?)',
      [hash('sha256', $token), $a['account_id'], now(), date('Y-m-d H:i:s', time() + $CFG['session_minutes'] * 60)]);
    return ['token' => $token, 'role' => $a['role'], 'name' => $a['full_name']];
}
function find_account($login) {
    return row('SELECT a.*, s.account_status FROM accounts a LEFT JOIN senior_citizens s USING(senior_id) WHERE a.username=? OR a.email=? OR s.id_number=? LIMIT 1', [$login, $login, $login]);
}
function p_login($in) {
    $login = str($in, 'username', 120);
    $pendingSenior = row('SELECT * FROM senior_citizens WHERE (id_number=? OR email=?) AND account_status="PENDING" LIMIT 1', [$login, $login]);
    if ($pendingSenior) {
        fail('Your registration is pending administrator confirmation. Please wait for confirmation.', 401);
    }
    $a = find_account($login);
    if (!$a) fail('Account not found.', 401);

    $status = $a['account_status'] ?? ($a['role'] === 'ADMIN' ? 'ACTIVE' : 'PENDING');
    if ($status === 'PENDING') fail('Your registration is pending administrator confirmation. Please wait for confirmation.', 401);
    if ($status === 'ARCHIVED') fail('Account archived.', 401);
    if (!$a['active'] || $status === 'INACTIVE' || $status === 'DEACTIVATED') fail('Account deactivated.', 401);

    if ($a['locked_until'] && $a['locked_until'] > now()) fail('Too many attempts. Try again in 15 minutes.', 429);
    if (!password_verify((string)($in['password'] ?? ''), $a['password_hash'])) {
        $n = $a['failed_logins'] + 1;
        q('UPDATE accounts SET failed_logins=?, locked_until=? WHERE account_id=?',
          [$n >= 5 ? 0 : $n, $n >= 5 ? date('Y-m-d H:i:s', time() + 900) : null, $a['account_id']]);
        fail('Incorrect username or password.', 401);
    }
    q('UPDATE accounts SET failed_logins=0, locked_until=NULL WHERE account_id=?', [$a['account_id']]);
    if ($a['role'] === 'ADMIN') log_action($a, 'LOGIN');
    return new_session($a);
}
/** Self-registration always creates a PENDING senior account; admins cannot be created here. */
function p_register($in) { create_senior($in, 'PENDING'); return null; }
function p_forgot($in) {
    global $CFG;
    $a = find_account(str($in, 'username', 120));
    if ($a && $a['email'] && $a['active'] && (!$a['reset_expires'] || $a['reset_expires'] < date('Y-m-d H:i:s', time() + 840))) {
        $code = (string)random_int(100000, 999999);
        q('UPDATE accounts SET reset_hash=?, reset_expires=?, reset_tries=0 WHERE account_id=?',
          [hash('sha256', $code), date('Y-m-d H:i:s', time() + 900), $a['account_id']]);
        @mail($a['email'], 'Password reset code', "Your code is $code. It expires in 15 minutes.", 'From: ' . $CFG['mail_from']);
    }
    return null; // same answer whether or not the account exists
}
function p_reset($in) {
    $a = find_account(str($in, 'username', 120));
    $bad = 'Invalid or expired code.';
    if (!$a || !$a['reset_hash'] || $a['reset_expires'] < now() || $a['reset_tries'] >= 5) fail($bad);
    if (!hash_equals($a['reset_hash'], hash('sha256', str($in, 'code', 6)))) {
        q('UPDATE accounts SET reset_tries=reset_tries+1 WHERE account_id=?', [$a['account_id']]);
        fail($bad);
    }
    q('UPDATE accounts SET password_hash=?, reset_hash=NULL, reset_expires=NULL, failed_logins=0, locked_until=NULL WHERE account_id=?',
      [password_rule((string)($in['new_password'] ?? '')), $a['account_id']]);
    q('DELETE FROM sessions WHERE account_id=?', [$a['account_id']]);
    return null;
}
