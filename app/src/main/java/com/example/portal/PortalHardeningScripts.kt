package com.example.portal

/**
 * Hardening CSS and JavaScript injected into the portal WebView and sandboxed HTML viewer
 * to enforce zero-export security while keeping forms, uploads, Manage Access, and Admin
 * user management fully interactive.
 */
object PortalHardeningScripts {

    val PORTAL_SECURITY_JS: String = """
        (function() {
          try {
            var ALLOWED_HOST = 'testingsurya.freedev.app';

            // 1. Inject strict zero-export stylesheet (hides download controls, disables selection outside inputs)
            var styleId = 'dp-zero-export-style';
            if (!document.getElementById(styleId)) {
              var style = document.createElement('style');
              style.id = styleId;
              style.textContent = [
                'a[href*="dl=1"], a[href*="raw.php"], a[download], button[data-download], .pdfnote, .installbtn {',
                '  display: none !important;',
                '  visibility: hidden !important;',
                '  pointer-events: none !important;',
                '}',
                'html, body, * {',
                '  -webkit-user-select: none !important;',
                '  user-select: none !important;',
                '  -webkit-touch-callout: none !important;',
                '}',
                'input, textarea, select, option, [contenteditable="true"] {',
                '  -webkit-user-select: text !important;',
                '  user-select: text !important;',
                '  -webkit-touch-callout: default !important;',
                '}'
              ].join('\n');
              (document.head || document.documentElement).appendChild(style);
            }

            function isEditable(el) {
              if (!el) return false;
              var tag = (el.tagName || '').toUpperCase();
              if (tag === 'INPUT' || tag === 'TEXTAREA' || tag === 'SELECT' || tag === 'OPTION') return true;
              if (el.isContentEditable) return true;
              return false;
            }

            function extractSlug(href) {
              try {
                var u = new URL(href, window.location.href);
                if (u.protocol === 'https:' && u.hostname.toLowerCase() === ALLOWED_HOST) {
                  if (u.pathname.toLowerCase().indexOf('view.php') !== -1) {
                    var p = u.searchParams.get('p');
                    if (p && p.trim().length > 0) return p.trim();
                  }
                }
              } catch (_) {}
              return null;
            }

            function isBlockedDownload(href) {
              try {
                var u = new URL(href, window.location.href);
                var p = u.pathname.toLowerCase();
                if (p.indexOf('raw.php') !== -1) return true;
                var dl = (u.searchParams.get('dl') || '').toLowerCase();
                if (dl === '1' || dl === 'true') return true;
              } catch (_) {}
              return false;
            }

            function isExternalUrl(href) {
              try {
                if (!href || href.startsWith('#') || href.startsWith('javascript:')) return false;
                var u = new URL(href, window.location.href);
                if (u.protocol !== 'https:' && u.protocol !== 'http:') return true;
                return u.hostname.toLowerCase() !== ALLOWED_HOST;
              } catch (_) {
                return false;
              }
            }

            function sanitizeDom() {
              var links = document.querySelectorAll('a');
              for (var i = 0; i < links.length; i++) {
                var a = links[i];
                var href = a.getAttribute('href') || '';
                if (a.hasAttribute('download') || isBlockedDownload(href)) {
                  a.style.setProperty('display', 'none', 'important');
                }
                if (a.getAttribute('target') === '_blank') {
                  a.removeAttribute('target');
                }
              }
              var hiddenNodes = document.querySelectorAll('.pdfnote, .installbtn');
              for (var j = 0; j < hiddenNodes.length; j++) {
                hiddenNodes[j].style.setProperty('display', 'none', 'important');
              }
            }

            function syncPortalState() {
              try {
                var bodyText = (document.body ? document.body.innerText : '') || '';
                var bodyLower = bodyText.toLowerCase();
                var urlStr = (window.location.href || '').toLowerCase();
                var hasPasswordInput = !!document.querySelector('input[type="password"]');

                var navCandidates = document.querySelectorAll('a, button');
                var hasLogout = false;
                var hasPortalNav = false;
                var isAdmin = false;

                for (var i = 0; i < navCandidates.length; i++) {
                  var el = navCandidates[i];
                  var txt = (el.innerText || '').trim().toLowerCase();
                  var href = (el.getAttribute('href') || '').toLowerCase();
                  if (href.indexOf('logout') !== -1 || txt === 'logout' || txt === 'log out' || txt === 'sign out') {
                    hasLogout = true;
                  }
                  if (
                    txt === 'overview' || txt === 'documents' || txt === 'account' ||
                    txt === 'my documents' || href.indexOf('account') !== -1 || href.indexOf('documents') !== -1
                  ) {
                    hasPortalNav = true;
                  }
                  if (
                    href.indexOf('users') !== -1 ||
                    href.indexOf('admin') !== -1 ||
                    href.indexOf('activity') !== -1 ||
                    href.indexOf('audit') !== -1 ||
                    txt === 'users' ||
                    txt === 'activity log' ||
                    txt === 'activity'
                  ) {
                    isAdmin = true;
                  }
                }

                var isLoginUrl = urlStr.indexOf('login') !== -1 || urlStr.indexOf('signin') !== -1;
                var hasGreeting = bodyLower.indexOf('hello,') !== -1 || bodyLower.indexOf('shared with me') !== -1;
                var isLoggedIn = !isLoginUrl && (hasLogout || hasPortalNav || hasGreeting || !hasPasswordInput);

                var section = 'overview';
                if (urlStr.indexOf('account') !== -1 || urlStr.indexOf('profile') !== -1) {
                  section = 'account';
                } else if (urlStr.indexOf('activity') !== -1 || urlStr.indexOf('audit') !== -1 || urlStr.indexOf('log') !== -1) {
                  section = 'activity';
                } else if (urlStr.indexOf('user') !== -1 || urlStr.indexOf('admin') !== -1) {
                  section = 'users';
                } else if (urlStr.indexOf('page=doc') !== -1 || urlStr.indexOf('tab=doc') !== -1 || urlStr.indexOf('documents') !== -1 || urlStr.indexOf('access') !== -1) {
                  section = 'documents';
                } else {
                  var activeEl = document.querySelector('.active, [aria-current="page"], .nav-link.active, .tab.active');
                  var activeTxt = activeEl ? (activeEl.innerText || '').trim().toLowerCase() : '';
                  if (activeTxt.indexOf('document') !== -1) section = 'documents';
                  else if (activeTxt.indexOf('activity') !== -1 || activeTxt.indexOf('audit') !== -1) section = 'activity';
                  else if (activeTxt.indexOf('user') !== -1 || activeTxt.indexOf('admin') !== -1) section = 'users';
                  else if (activeTxt.indexOf('account') !== -1 || activeTxt.indexOf('profile') !== -1) section = 'account';
                }

                if (window.DocPortalBridge && window.DocPortalBridge.onPortalStateChanged) {
                  window.DocPortalBridge.onPortalStateChanged(section, isLoggedIn, isAdmin, document.title || 'Document Portal');
                }
              } catch (_) {}
            }

            if (!window.__dpSecurityInstalled) {
              window.__dpSecurityInstalled = true;

              document.addEventListener('contextmenu', function(e) {
                if (!isEditable(e.target)) {
                  e.preventDefault();
                  return false;
                }
              }, true);

              ['copy', 'cut', 'dragstart'].forEach(function(evtName) {
                document.addEventListener(evtName, function(e) {
                  if (!isEditable(e.target)) {
                    e.preventDefault();
                    return false;
                  }
                }, true);
              });

              document.addEventListener('selectstart', function(e) {
                if (!isEditable(e.target)) {
                  e.preventDefault();
                  return false;
                }
              }, true);

              // Capture link taps to route view.php?p=<slug> natively and block downloads/external links
              document.addEventListener('click', function(e) {
                var target = e.target;
                while (target && target !== document && target.tagName !== 'A') {
                  target = target.parentElement;
                }
                if (!target || target.tagName !== 'A') return;
                var href = target.getAttribute('href') || '';
                if (!href) return;

                var slug = extractSlug(href);
                if (slug) {
                  e.preventDefault();
                  e.stopPropagation();
                  if (window.DocPortalBridge && window.DocPortalBridge.openDocument) {
                    window.DocPortalBridge.openDocument(slug);
                  }
                  return false;
                }

                if (target.hasAttribute('download') || isBlockedDownload(href)) {
                  e.preventDefault();
                  e.stopPropagation();
                  if (window.DocPortalBridge && window.DocPortalBridge.notifyBlockedDownload) {
                    window.DocPortalBridge.notifyBlockedDownload();
                  }
                  return false;
                }

                if (isExternalUrl(href)) {
                  e.preventDefault();
                  e.stopPropagation();
                  if (window.DocPortalBridge && window.DocPortalBridge.notifyBlockedExternal) {
                    window.DocPortalBridge.notifyBlockedExternal();
                  }
                  return false;
                }
              }, true);

              // Override window.open so popups never escape the app
              window.open = function(url) {
                if (url) {
                  var slug = extractSlug(String(url));
                  if (slug && window.DocPortalBridge && window.DocPortalBridge.openDocument) {
                    window.DocPortalBridge.openDocument(slug);
                    return null;
                  }
                  if (isBlockedDownload(String(url))) {
                    if (window.DocPortalBridge && window.DocPortalBridge.notifyBlockedDownload) {
                      window.DocPortalBridge.notifyBlockedDownload();
                    }
                    return null;
                  }
                  if (!isExternalUrl(String(url))) {
                    window.location.href = String(url);
                  } else if (window.DocPortalBridge && window.DocPortalBridge.notifyBlockedExternal) {
                    window.DocPortalBridge.notifyBlockedExternal();
                  }
                }
                return null;
              };

              // Observe dynamic DOM updates (Manage Access, Admin -> Users, tab switches)
              var observer = new MutationObserver(function() {
                sanitizeDom();
                syncPortalState();
              });
              if (document.body) {
                observer.observe(document.body, { childList: true, subtree: true });
              }
            }

            // Navigation helper invoked by the native Material 3 sidebar drawer
            window.__dpNavigateSection = function(section) {
              var keywords = {
                overview: ['overview', 'dashboard', 'home'],
                documents: ['documents', 'my documents', 'files', 'docs'],
                users: ['users', 'manage users', 'user management'],
                activity: ['activity log', 'activity', 'audit log', 'audit'],
                account: ['account', 'profile', 'settings'],
                logout: ['logout', 'log out', 'sign out']
              };
              var targets = keywords[section] || [];
              var clickable = document.querySelectorAll('nav a, nav button, .nav a, .sidebar a, .menu a, header a, a, button');
              for (var k = 0; k < targets.length; k++) {
                var kw = targets[k];
                for (var i = 0; i < clickable.length; i++) {
                  var el = clickable[i];
                  var txt = (el.innerText || '').trim().toLowerCase();
                  var href = (el.getAttribute('href') || '').toLowerCase();
                  if (href.indexOf('view.php') !== -1 || href.indexOf('raw.php') !== -1) continue;
                  if (section !== 'logout' && (href.indexOf('logout') !== -1 || txt.indexOf('logout') !== -1 || txt.indexOf('sign out') !== -1)) continue;
                  if (txt === kw || txt.indexOf(kw) === 0 || href.indexOf(kw.replace(/\s+/g, '')) !== -1) {
                    el.click();
                    setTimeout(syncPortalState, 220);
                    return true;
                  }
                }
              }
              if (section === 'overview') {
                window.location.href = 'https://testingsurya.freedev.app/docs/';
                return true;
              }
              return false;
            };

            sanitizeDom();
            syncPortalState();
          } catch (_) {}
        })();
    """.trimIndent()

    /**
     * CSS & JS injected into the sandboxed native HTML document viewer.
     */
    val SANDBOXED_HTML_SECURITY_JS: String = """
        (function() {
          try {
            var style = document.createElement('style');
            style.textContent = [
              'html, body, * {',
              '  -webkit-user-select: none !important;',
              '  user-select: none !important;',
              '  -webkit-touch-callout: none !important;',
              '}',
              'a[download], a[href*="dl=1"] { display: none !important; }'
            ].join('\n');
            (document.head || document.documentElement).appendChild(style);
            ['contextmenu', 'copy', 'cut', 'selectstart', 'dragstart'].forEach(function(evt) {
              document.addEventListener(evt, function(e) { e.preventDefault(); return false; }, true);
            });
            window.open = function() { return null; };
          } catch (_) {}
        })();
    """.trimIndent()

    /**
     * Synchronizes the portal WebView (and offline.html) with the user's selected
     * Light or Dark mode without breaking buttons, badges, or form inputs.
     */
    fun buildThemeSyncJs(isDark: Boolean): String {
        val mode = if (isDark) "dark" else "light"
        return """
            (function() {
              try {
                var isDark = ${if (isDark) "true" else "false"};
                var root = document.documentElement;
                root.setAttribute('data-theme', '$mode');
                root.style.colorScheme = '$mode';
                if (document.body) {
                  document.body.setAttribute('data-theme', '$mode');
                }
                var styleId = 'dp-app-theme-override';
                var existing = document.getElementById(styleId);
                if (!existing) {
                  existing = document.createElement('style');
                  existing.id = styleId;
                  (document.head || root).appendChild(existing);
                }
                if (!isDark) {
                  existing.textContent = [
                    ':root {',
                    '  color-scheme: light !important;',
                    '  --bg: #F3F6F8 !important;',
                    '  --background: #F3F6F8 !important;',
                    '  --card: #FFFFFF !important;',
                    '  --surface: #FFFFFF !important;',
                    '  --text: #000000 !important;',
                    '  --muted: #1F2937 !important;',
                    '  --border: #CBD5E1 !important;',
                    '  --primary: #4357C9 !important;',
                    '}',
                    'html, body {',
                    '  background-color: #F3F6F8 !important;',
                    '  background: #F3F6F8 !important;',
                    '  color: #000000 !important;',
                    '}',
                    'main, header, nav, aside, footer, .topbar, .navbar, .sidebar, .card, .panel, .box, .tile, .stat, .modal, .modal-content, .dialog, .dropdown-menu, .list-group-item, table, .table-wrap {',
                    '  background-color: #FFFFFF !important;',
                    '  color: #000000 !important;',
                    '  border-color: #CBD5E1 !important;',
                    '}',
                    'h1, h2, h3, h4, h5, h6, p, span, div, section, article, label, td, th, li, strong, b, small, .muted, .sub, .hint, .meta, .caption, .text-muted {',
                    '  color: #000000 !important;',
                    '}',
                    'thead, th {',
                    '  background-color: #E8EEF5 !important;',
                    '  color: #000000 !important;',
                    '}',
                    'tr:nth-child(even) td {',
                    '  background-color: #F8FAFC !important;',
                    '}',
                    'input, textarea, select, option {',
                    '  background-color: #FFFFFF !important;',
                    '  color: #000000 !important;',
                    '  border: 1px solid #94A3B8 !important;',
                    '}',
                    'input::placeholder, textarea::placeholder {',
                    '  color: #374151 !important;',
                    '}',
                    'a:not(.btn):not(button) {',
                    '  color: #2B3EA8 !important;',
                    '}',
                    '.btn-primary, button[type="submit"], input[type="submit"], .primary {',
                    '  background-color: #4357C9 !important;',
                    '  color: #FFFFFF !important;',
                    '}',
                    '.btn-danger, .danger, [class*="danger"], [class*="delete"] {',
                    '  color: #FFFFFF !important;',
                    '}'
                  ].join('\n');
                  return;
                }
                existing.textContent = [
                  ':root {',
                  '  color-scheme: dark !important;',
                  '  --bg: #0F172A !important;',
                  '  --background: #0F172A !important;',
                  '  --card: #1E293B !important;',
                  '  --surface: #1E293B !important;',
                  '  --text: #F1F5F9 !important;',
                  '  --muted: #94A3B8 !important;',
                  '  --border: #334155 !important;',
                  '  --primary: #6E82F0 !important;',
                  '}',
                  'html, body {',
                  '  background-color: #0F172A !important;',
                  '  background: #0F172A !important;',
                  '  color: #F1F5F9 !important;',
                  '}',
                  'main, header, nav, aside, footer, .topbar, .navbar, .sidebar, .card, .panel, .box, .tile, .stat, .modal, .modal-content, .dialog, .dropdown-menu, .list-group-item, table, .table-wrap {',
                  '  background-color: #1E293B !important;',
                  '  color: #F1F5F9 !important;',
                  '  border-color: #334155 !important;',
                  '}',
                  'div, section, article, form, ul, li, p, span, h1, h2, h3, h4, h5, h6, label, small, strong, b, td, th {',
                  '  border-color: #334155 !important;',
                  '}',
                  'h1, h2, h3, h4, h5, h6, p, label, td, li, strong, b {',
                  '  color: #F1F5F9 !important;',
                  '}',
                  'small, .muted, .sub, .hint, .meta, .caption, .text-muted {',
                  '  color: #94A3B8 !important;',
                  '}',
                  'thead, th {',
                  '  background-color: #162033 !important;',
                  '  color: #CBD5E1 !important;',
                  '}',
                  'tr:nth-child(even) td {',
                  '  background-color: #182336 !important;',
                  '}',
                  'input, textarea, select {',
                  '  background-color: #0F172A !important;',
                  '  color: #F1F5F9 !important;',
                  '  border: 1px solid #475569 !important;',
                  '}',
                  'input::placeholder, textarea::placeholder {',
                  '  color: #94A3B8 !important;',
                  '}',
                  'a:not(.btn):not(button) {',
                  '  color: #7DD3FC !important;',
                  '}',
                  'button, .btn, input[type="submit"], input[type="button"] {',
                  '  border-color: #475569 !important;',
                  '}',
                  '.btn-primary, button[type="submit"], input[type="submit"], .primary {',
                  '  background-color: #4357C9 !important;',
                  '  color: #FFFFFF !important;',
                  '}',
                  '.btn-danger, .danger, [class*="danger"], [class*="delete"] {',
                  '  color: #FFFFFF !important;',
                  '}',
                  'hr {',
                  '  border-color: #334155 !important;',
                  '}'
                ].join('\n');
              } catch (_) {}
            })();
        """.trimIndent()
    }
}
