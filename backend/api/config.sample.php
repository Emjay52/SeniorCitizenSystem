<?php
// Copy to config.php (never commit it, never put these values in the Android app).
return [
  'dsn' => 'mysql:host=127.0.0.1;dbname=senior_db;charset=utf8mb4',
  'user' => 'senior_app',
  'pass' => 'CHANGE_ME',
  'require_https' => true,          // false only for local testing
  'session_minutes' => 30,          // idle timeout
  'session_max_hours' => 8,
  'mail_from' => 'no-reply@example.com',
  'timezone' => 'Asia/Manila',
];
