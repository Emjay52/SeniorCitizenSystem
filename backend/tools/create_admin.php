<?php
// Creates (or resets) an administrator. Command line only.
// Usage: ADMIN_PASSWORD='...' php create_admin.php username email "Full Name"
if (PHP_SAPI !== 'cli') exit;
require __DIR__ . '/../api/lib.php';
[, $user, $email, $name] = $argv + [null, null, null, null];
$pass = getenv('ADMIN_PASSWORD');
if (!$name || !$pass) exit("Usage: ADMIN_PASSWORD='...' php create_admin.php username email \"Full Name\"\n");
try {
    q("INSERT INTO accounts(role,username,email,full_name,password_hash) VALUES('ADMIN',?,?,?,?)
       ON DUPLICATE KEY UPDATE password_hash=IF(role='ADMIN',VALUES(password_hash),password_hash), active=IF(role='ADMIN',1,active)",
      [$user, $email, $name, password_rule($pass)]);
    echo "Administrator ready: $user\n";
} catch (ApiError $e) { exit($e->getMessage() . "\n"); }
