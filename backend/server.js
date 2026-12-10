const express = require('express');
const cors = require('cors');
require('dotenv').config();

const { ApiError, verifySession } = require('./lib/db');
const authRoutes = require('./routes/auth');
const adminRoutes = require('./routes/admin');
const seniorRoutes = require('./routes/senior');

const app = express();
app.use(cors());
app.use(express.json({ limit: '10mb' }));

function reply(res, code, ok, message, data = null) {
  res.status(code).json({ ok, message, data });
}

// Request handler routing engine
app.all('*', async (req, res) => {
  try {
    if (req.method !== 'POST') {
      return reply(res, 405, false, 'POST required.');
    }

    // Determine target route from query param (?route=...) or URL path
    let route = (req.query.route || req.path || '').replace(/^\/+/, '');
    if (route === 'index.php') {
      route = (req.query.route || '').replace(/^\/+/, '');
    }

    const inObj = req.body || {};

    // 1. Public Auth Routes
    const publicMap = {
      'login': authRoutes.p_login,
      'register': authRoutes.p_register,
      'forgot': authRoutes.p_forgot,
      'reset': authRoutes.p_reset
    };

    if (publicMap[route]) {
      const result = await publicMap[route](inObj);
      return reply(res, 200, true, 'OK', result);
    }

    // 2. Session verification for all other routes
    const authHeader = req.headers.authorization || req.headers.redirect_authorization || '';
    const match = authHeader.match(/^Bearer ([a-f0-9]{64})$/i);
    if (!match) {
      return reply(res, 401, false, 'Please log in.');
    }

    const who = await verifySession(match[1]);

    // Handle logout & password change
    if (route === 'logout') {
      const { db } = require('./firebase-config');
      const { sha256 } = require('./lib/db');
      if (db) {
        await db.collection('sessions').doc(sha256(match[1])).delete();
      }
      return reply(res, 200, true, 'Logged out.');
    }

    if (route === 'password') {
      const { verifyPassword, hashPassword, fail } = require('./lib/db');
      const { db } = require('./firebase-config');
      if (!verifyPassword(inObj.current_password || '', who.password_hash)) {
        fail('Current password is wrong.');
      }
      const newHash = hashPassword(inObj.new_password);
      if (db) {
        await db.collection('accounts').doc(String(who.account_id)).update({ password_hash: newHash });
      }
      return reply(res, 200, true, 'Password changed.');
    }

    if (route.includes('cashout') || route.includes('cash_out')) {
      if (route.startsWith('admin/') || route.startsWith('a_')) {
        const [prefix, actionName] = route.split('/');
        const fnName = 'a_' + (actionName || '').replace(/[^a-z_]/g, '');
        if (typeof adminRoutes[fnName] === 'function') {
          const result = await adminRoutes[fnName](inObj, who);
          if (typeof result === 'string') return reply(res, 200, true, result);
          return reply(res, 200, true, 'OK', result);
        }
      }
      const result = await seniorRoutes.s_cashout(inObj, who);
      if (typeof result === 'string') return reply(res, 200, true, result);
      return reply(res, 200, true, 'OK', result);
    }

    if (route === 'admin/application_delete' || route === 'application_delete') {
      const result = await adminRoutes.a_application_delete(inObj, who);
      if (typeof result === 'string') return reply(res, 200, true, result);
      return reply(res, 200, true, 'OK', result);
    }

    // 3. Role-based routes
    const [prefix, actionName] = route.split('/');
    if (prefix === 'admin') {
      if (who.role !== 'ADMIN') return reply(res, 403, false, 'You are not allowed to do that.');
      const fnName = 'a_' + (actionName || '').replace(/[^a-z_]/g, '');
      if (typeof adminRoutes[fnName] !== 'function') return reply(res, 404, false, 'Unknown route.');
      const result = await adminRoutes[fnName](inObj, who);
      if (typeof result === 'string') return reply(res, 200, true, result);
      return reply(res, 200, true, 'OK', result);
    }

    if (prefix === 'me') {
      const fnName = 's_' + (actionName || '').replace(/[^a-z_]/g, '');
      if (typeof seniorRoutes[fnName] !== 'function') return reply(res, 404, false, 'Unknown route.');
      const result = await seniorRoutes[fnName](inObj, who);
      if (typeof result === 'string') return reply(res, 200, true, result);
      return reply(res, 200, true, 'OK', result);
    }

    return reply(res, 404, false, 'Unknown route.');

  } catch (err) {
    if (err instanceof ApiError) {
      return reply(res, err.code, false, err.message);
    }
    console.error('[Server Error]', err);
    return reply(res, 500, false, 'Server error. Please try again.');
  }
});

const PORT = process.env.PORT || 3000;
app.listen(PORT, () => {
  console.log(`=======================================================`);
  console.log(`Senior Citizen System Node.js & Firebase Server`);
  console.log(`Server listening on port ${PORT}`);
  console.log(`Base URL: http://localhost:${PORT}/ or http://10.0.2.2:${PORT}/`);
  console.log(`=======================================================`);
});
