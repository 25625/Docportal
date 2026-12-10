package com.example.portal

/**
 * Hardening CSS and JavaScript injected into the portal WebView and sandboxed HTML viewer
 * to enforce zero-export security while keeping forms, uploads, Manage Access, and Admin
 * user management fully interactive.
 */
object PortalHardeningScripts {

    /**
     * Ensures abbreviation hints are enabled by default and removes the redundant top
     * guide/workbench header box inside HTML documents.
     */
    val DOC_HEADER_CLEANUP_JS: String = """
        (function() {
          if (window.__dpDocHeaderCleaned) return;
          window.__dpDocHeaderCleaned = true;

          function applyDocCleanup() {
            try {
              var candidates = document.querySelectorAll('button, [role="button"], input[type="checkbox"], label, a');
              var abbrBtn = null;
              for (var i = 0; i < candidates.length; i++) {
                var el = candidates[i];
                var txt = (el.textContent || el.getAttribute('aria-label') || el.getAttribute('title') || '').trim();
                if (/abbreviation\s*hints/i.test(txt)) {
                  abbrBtn = el;
                  break;
                }
              }

              // Ensure abbreviations are enabled by default
              if (abbrBtn) {
                var labelTxt = (abbrBtn.textContent || '').trim().toLowerCase();
                var ariaPressed = abbrBtn.getAttribute('aria-pressed');
                var isOff = labelTxt.indexOf(': off') !== -1 ||
                  /\boff\b/.test(labelTxt) ||
                  ariaPressed === 'false' ||
                  (abbrBtn.tagName === 'INPUT' && abbrBtn.type === 'checkbox' && !abbrBtn.checked);
                if (isOff && !abbrBtn.__dpAutoEnabled) {
                  abbrBtn.__dpAutoEnabled = true;
                  try { abbrBtn.click(); } catch (_) {}
                }
              }
              if (document.body) {
                document.body.classList.remove('abbr-off', 'no-abbr', 'hints-off', 'abbreviations-off');
                if (document.body.getAttribute('data-abbr') === 'off') {
                  document.body.setAttribute('data-abbr', 'on');
                }
                if (document.body.getAttribute('data-hints') === 'off') {
                  document.body.setAttribute('data-hints', 'on');
                }
              }

              // Hide the top guide/workbench header box containing the Abbreviation hints toggle
              if (abbrBtn) {
                var headerBox = abbrBtn.closest('header, [role="banner"], .topbar, .top-bar, .app-header, .site-header, .guide-header, .doc-header, .hero-header, .masthead');
                if (headerBox && (headerBox === document.body || headerBox === document.documentElement || headerBox.querySelector('main, article'))) {
                  headerBox = null;
                }
                if (!headerBox) {
                  var cur = abbrBtn.parentElement;
                  var best = null;
                  while (cur && cur !== document.body && cur !== document.documentElement) {
                    var tag = (cur.tagName || '').toUpperCase();
                    if (tag === 'MAIN' || tag === 'ARTICLE') break;
                    var fullText = (cur.textContent || '');
                    if (/start the guided summary|abbreviations a to z/i.test(fullText) || cur.querySelector('main, article')) {
                      break;
                    }
                    if (fullText.length < 600) {
                      best = cur;
                    }
                    cur = cur.parentElement;
                  }
                  headerBox = best;
                }
                if (headerBox && headerBox !== document.body && headerBox !== document.documentElement) {
                  var cs = window.getComputedStyle ? window.getComputedStyle(headerBox) : null;
                  var wasFixed = cs && cs.position === 'fixed';
                  headerBox.style.setProperty('display', 'none', 'important');
                  headerBox.style.setProperty('height', '0', 'important');
                  headerBox.style.setProperty('margin', '0', 'important');
                  headerBox.style.setProperty('padding', '0', 'important');
                  headerBox.style.setProperty('border', '0', 'important');
                  headerBox.style.setProperty('overflow', 'hidden', 'important');
                  if (wasFixed && document.body) {
                    document.body.style.setProperty('padding-top', '0', 'important');
                  }
                }
              }
            } catch (_) {}
          }

          if (document.readyState === 'loading') {
            document.addEventListener('DOMContentLoaded', applyDocCleanup);
          } else {
            applyDocCleanup();
          }
          setTimeout(applyDocCleanup, 80);
          setTimeout(applyDocCleanup, 350);
        })();
    """.trimIndent()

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
                // The app's side menu replaces the portal's own top menu.
                'header.bar nav { display: none !important; }',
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

            // Keep the view.php "Source specs" bar strictly on a single line;
            // use a compact dropdown + action button whenever 2+ source specs exist.
            function upgradeSourceSpecsBar() {
              try {
                var path = (window.location.pathname || '').toLowerCase();
                if (path.indexOf('view.php') === -1) return;
                if (document.querySelector('.dp-src-bar[data-dp-upgraded="1"]')) return;

                var srcNodes = document.querySelectorAll('[data-src-slug]');
                if (!srcNodes || srcNodes.length === 0) return;

                var specs = [];
                var seen = {};
                for (var i = 0; i < srcNodes.length; i++) {
                  var node = srcNodes[i];
                  var slug = (node.getAttribute('data-src-slug') || '').trim();
                  if (!slug || seen[slug]) continue;
                  seen[slug] = true;
                  var title = (node.getAttribute('data-src-title') || '').trim();
                  var access = (node.getAttribute('data-src-access') || 'request').trim().toLowerCase();
                  var badge = '';
                  var badgeEl = node.querySelector('.badge, .tag, .ext, .pill, small, code');
                  if (badgeEl) {
                    var bt = (badgeEl.textContent || '').trim();
                    if (bt.length > 0 && bt.length <= 8) badge = bt.toUpperCase();
                  }
                  if (!badge) {
                    var bm = (node.textContent || '').match(/\b(PDF|DOCX|XLSX|PPTX|HTML|CSV|TXT)\b/i);
                    if (bm) badge = bm[1].toUpperCase();
                  }
                  var actionEl = node.tagName === 'A' || node.tagName === 'BUTTON'
                    ? node
                    : node.querySelector('a, button');
                  var href = actionEl && actionEl.getAttribute ? (actionEl.getAttribute('href') || '') : '';
                  specs.push({
                    slug: slug,
                    title: title || slug,
                    access: access,
                    badge: badge,
                    href: href,
                    node: node,
                    actionEl: actionEl
                  });
                }
                if (specs.length === 0) return;

                // Find the smallest ancestor bar containing all source spec nodes (without swallowing the header or iframe)
                var container = srcNodes[0].parentElement;
                while (container && container !== document.body && container !== document.documentElement) {
                  var containsAll = true;
                  for (var k = 0; k < srcNodes.length; k++) {
                    if (!container.contains(srcNodes[k])) {
                      containsAll = false;
                      break;
                    }
                  }
                  if (containsAll) {
                    var parent = container.parentElement;
                    if (parent && parent !== document.body && parent !== document.documentElement &&
                        !parent.querySelector('iframe') &&
                        !/source\s*spec/i.test(container.textContent || '') &&
                        /source\s*spec/i.test(parent.textContent || '') &&
                        (parent.textContent || '').length < 400) {
                      container = parent;
                    }
                    break;
                  }
                  container = container.parentElement;
                }
                if (!container || container === document.body || container === document.documentElement) return;
                if (container.querySelector('iframe')) return;

                // Preserve original children hidden so any portal scripts/references stay intact
                var hiddenWrap = document.createElement('div');
                hiddenWrap.style.setProperty('display', 'none', 'important');
                hiddenWrap.setAttribute('aria-hidden', 'true');
                while (container.firstChild) {
                  hiddenWrap.appendChild(container.firstChild);
                }
                container.appendChild(hiddenWrap);

                container.style.setProperty('padding', '0', 'important');
                container.style.setProperty('display', 'block', 'important');

                var bar = document.createElement('div');
                bar.className = 'dp-src-bar';
                bar.setAttribute('data-dp-upgraded', '1');

                var label = document.createElement('span');
                label.className = 'dp-src-label';
                label.textContent = specs.length > 1 ? 'Source specs:' : 'Source spec:';
                bar.appendChild(label);

                var selectedIdx = 0;

                var actionBtn = document.createElement('button');
                actionBtn.type = 'button';
                actionBtn.className = 'dp-src-action';

                function syncActionButton() {
                  var item = specs[selectedIdx];
                  if (!item) return;
                  actionBtn.classList.remove('dp-src-open', 'dp-src-request', 'dp-src-waiting');
                  if (item.access === 'open') {
                    actionBtn.textContent = 'Open';
                    actionBtn.disabled = false;
                    actionBtn.classList.add('dp-src-open');
                  } else if (item.access === 'waiting') {
                    actionBtn.textContent = 'Waiting';
                    actionBtn.disabled = true;
                    actionBtn.classList.add('dp-src-waiting');
                  } else {
                    actionBtn.textContent = 'Request';
                    actionBtn.disabled = false;
                    actionBtn.classList.add('dp-src-request');
                  }
                }

                if (specs.length === 1) {
                  var singleTitle = document.createElement('span');
                  singleTitle.className = 'dp-src-single-title';
                  singleTitle.textContent = specs[0].title;
                  bar.appendChild(singleTitle);
                  if (specs[0].badge) {
                    var badgeSpan = document.createElement('span');
                    badgeSpan.className = 'dp-src-badge';
                    badgeSpan.textContent = specs[0].badge;
                    bar.appendChild(badgeSpan);
                  }
                } else {
                  var select = document.createElement('select');
                  select.className = 'dp-src-select';
                  select.setAttribute('aria-label', 'Select source specification');
                  for (var s = 0; s < specs.length; s++) {
                    var opt = document.createElement('option');
                    opt.value = String(s);
                    var suffix = specs[s].badge ? ' (' + specs[s].badge + ')' : '';
                    opt.textContent = specs[s].title + suffix;
                    select.appendChild(opt);
                  }
                  select.addEventListener('change', function() {
                    selectedIdx = parseInt(select.value, 10) || 0;
                    syncActionButton();
                  });
                  bar.appendChild(select);
                }

                syncActionButton();

                actionBtn.addEventListener('click', function(e) {
                  e.preventDefault();
                  e.stopPropagation();
                  var item = specs[selectedIdx];
                  if (!item) return;
                  if (item.access === 'open') {
                    if (window.DocPortalBridge && window.DocPortalBridge.openDocument) {
                      window.DocPortalBridge.openDocument(item.slug);
                    } else if (item.href) {
                      window.location.href = item.href;
                    }
                  } else if (item.access !== 'waiting') {
                    if (item.actionEl && typeof item.actionEl.click === 'function') {
                      item.actionEl.click();
                    } else {
                      window.location.href = 'https://testingsurya.freedev.app/docs/library.php';
                    }
                  }
                });

                bar.appendChild(actionBtn);
                container.appendChild(bar);
              } catch (_) {}
            }

            // Best-effort same-origin iframe cleanup (sandboxed iframes are handled by WebViewClient injection)
            function cleanAccessibleIframes() {
              try {
                var iframes = document.querySelectorAll('iframe');
                for (var i = 0; i < iframes.length; i++) {
                  var frame = iframes[i];
                  if (!frame.__dpCleanHooked) {
                    frame.__dpCleanHooked = true;
                    frame.addEventListener('load', function(evt) {
                      try {
                        var doc = evt.target && evt.target.contentDocument;
                        if (doc && doc.defaultView && !doc.defaultView.__dpDocHeaderCleaned) {
                          var sc = doc.createElement('script');
                          sc.textContent = window.__dpDocCleanupSource || '';
                          (doc.body || doc.documentElement).appendChild(sc);
                        }
                      } catch (_) {}
                    });
                  }
                  try {
                    var docNow = frame.contentDocument;
                    if (docNow && docNow.readyState !== 'loading' && docNow.defaultView && !docNow.defaultView.__dpDocHeaderCleaned) {
                      var scNow = docNow.createElement('script');
                      scNow.textContent = window.__dpDocCleanupSource || '';
                      (docNow.body || docNow.documentElement).appendChild(scNow);
                    }
                  } catch (_) {}
                }
              } catch (_) {}
            }

            function syncPortalState() {
              try {
                // The portal describes the logged-in user in <meta name="dp-user"> (newer portals).
                var meta = document.querySelector('meta[name="dp-user"]');
                var path = (window.location.pathname || '').toLowerCase();
                var isLoggedIn = false;
                var isAdmin = false;
                var requests = 0;
                if (meta) {
                  isLoggedIn = true;
                  isAdmin = meta.getAttribute('data-admin') === '1';
                  requests = parseInt(meta.getAttribute('data-requests') || '0', 10) || 0;
                } else {
                  isLoggedIn = !document.querySelector('input[type="password"]') && path.indexOf('login') === -1 && path.indexOf('install') === -1;
                  isAdmin = !!document.querySelector('a[href*="admin/users"]');
                }
                if (path.indexOf('login.php') !== -1) isLoggedIn = false;

                var section = 'overview';
                if (path.indexOf('/admin/users') !== -1) section = 'users';
                else if (path.indexOf('/admin/groups') !== -1) section = 'groups';
                else if (path.indexOf('/admin/log') !== -1) section = 'activity';
                else if (path.indexOf('library.php') !== -1) section = 'library';
                else if (path.indexOf('requests.php') !== -1) section = 'requests';
                else if (path.indexOf('account.php') !== -1) section = 'account';
                else if (/(dashboard|manage|edit|view)\.php/.test(path)) section = 'documents';

                if (window.DocPortalBridge && window.DocPortalBridge.onPortalStateChanged) {
                  window.DocPortalBridge.onPortalStateChanged(section, isLoggedIn, isAdmin, document.title || 'Document Portal', requests);
                }
              } catch (_) {}
            }

            var scrolledElements = window.__dpScrolledElements || [];
            window.__dpScrolledElements = scrolledElements;
            function updateScrollState(scrolledTarget) {
              try {
                if (scrolledTarget && scrolledTarget !== document && scrolledTarget !== window && scrolledTarget !== document.documentElement && scrolledTarget !== document.body) {
                  var top = scrolledTarget.scrollTop || 0;
                  var idx = scrolledElements.indexOf(scrolledTarget);
                  if (top > 0) {
                    if (idx === -1) scrolledElements.push(scrolledTarget);
                  } else if (idx !== -1) {
                    scrolledElements.splice(idx, 1);
                  }
                }
                for (var i = scrolledElements.length - 1; i >= 0; i--) {
                  var el = scrolledElements[i];
                  if (!el || !el.isConnected || (el.scrollTop || 0) <= 0) {
                    scrolledElements.splice(i, 1);
                  }
                }
                var winTop = window.scrollY || window.pageYOffset ||
                  (document.documentElement ? document.documentElement.scrollTop : 0) ||
                  (document.body ? document.body.scrollTop : 0) || 0;
                var hasIframe = !!document.querySelector('iframe');
                var canPull = winTop <= 0 && scrolledElements.length === 0 && !hasIframe;
                if (canPull !== window.__dpLastCanPull) {
                  window.__dpLastCanPull = canPull;
                  if (window.DocPortalBridge && window.DocPortalBridge.onScrollStateChanged) {
                    window.DocPortalBridge.onScrollStateChanged(canPull);
                  }
                }
              } catch (_) {}
            }

            if (!window.__dpSecurityInstalled) {
              window.__dpSecurityInstalled = true;

              document.addEventListener('scroll', function(e) {
                updateScrollState(e.target);
              }, true);
              window.addEventListener('scroll', function() {
                updateScrollState(null);
              }, { passive: true });
              window.addEventListener('pageshow', function() {
                updateScrollState(null);
              });
              document.addEventListener('touchstart', function(e) {
                var node = e.target;
                while (node && node !== document) {
                  if ((node.scrollTop || 0) > 0) {
                    updateScrollState(node);
                    return;
                  }
                  node = node.parentElement;
                }
                updateScrollState(null);
              }, { capture: true, passive: true });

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

                // Links outside the portal are not blocked: the app opens them in the phone's browser.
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
                  // Portal pages load here; other sites are handed to the phone's browser by the app.
                  window.location.href = String(url);
                }
                return null;
              };

              // Observe dynamic DOM updates (Manage Access, Admin -> Users, tab switches)
              var observer = new MutationObserver(function() {
                sanitizeDom();
                upgradeSourceSpecsBar();
                cleanAccessibleIframes();
                syncPortalState();
                updateScrollState(null);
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
              if (section === 'logout') {
                var lf = document.querySelector('form[action*="logout"]');
                if (lf) { lf.submit(); return true; }
              }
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

            window.__dpDocCleanupSource = ${org.json.JSONObject.quote(DOC_HEADER_CLEANUP_JS)};
            sanitizeDom();
            upgradeSourceSpecsBar();
            cleanAccessibleIframes();
            syncPortalState();
            window.__dpLastCanPull = null;
            updateScrollState(null);
          } catch (_) {}
        })();
    """.trimIndent()

    /**
     * Injects [DOC_HEADER_CLEANUP_JS] into an HTML document string (for sandboxed iframe responses).
     * Respects any CSP nonce if present, or ensures inline script execution is allowed when needed.
     */
    fun injectDocCleanupIntoHtml(html: String, cspHeader: String?): Pair<String, String?> {
        val nonce = cspHeader?.let {
            Regex("'nonce-([^']+)'", RegexOption.IGNORE_CASE).find(it)?.groupValues?.getOrNull(1)
        }
        val nonceAttr = if (!nonce.isNullOrBlank()) " nonce=\"$nonce\"" else ""
        val scriptTag = "<script$nonceAttr>$DOC_HEADER_CLEANUP_JS</script>"

        val modifiedHtml = when {
            html.contains("</body>", ignoreCase = true) ->
                html.replaceFirst(Regex("</body>", RegexOption.IGNORE_CASE), Regex.escapeReplacement("$scriptTag</body>"))
            html.contains("</html>", ignoreCase = true) ->
                html.replaceFirst(Regex("</html>", RegexOption.IGNORE_CASE), Regex.escapeReplacement("$scriptTag</html>"))
            else -> html + scriptTag
        }

        val updatedCsp = if (cspHeader != null && nonce.isNullOrBlank()) {
            val lower = cspHeader.lowercase()
            if (lower.contains("script-src") && !lower.contains("'unsafe-inline'")) {
                cspHeader.replace(
                    Regex("script-src([^;]*)", RegexOption.IGNORE_CASE),
                    "script-src 'unsafe-inline'$1"
                )
            } else {
                cspHeader
            }
        } else {
            cspHeader
        }

        return modifiedHtml to updatedCsp
    }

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
            // "Open in new tab" links (e.g. EDA Playground): the app opens them in the phone's browser.
            window.open = function(u) { try { if (u) { window.location.href = String(u); } } catch (_) {} return null; };
          } catch (_) {}
        })();
        $DOC_HEADER_CLEANUP_JS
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
                    '}',
                    '.dp-src-bar {',
                    '  display: flex !important; flex-direction: row !important; flex-wrap: nowrap !important;',
                    '  align-items: center !important; gap: 8px !important; width: 100% !important;',
                    '  box-sizing: border-box !important; white-space: nowrap !important;',
                    '  padding: 6px 12px !important; min-height: 44px !important;',
                    '  background-color: #EEF2F7 !important; border-bottom: 1px solid #CBD5E1 !important;',
                    '}',
                    '.dp-src-label {',
                    '  flex: 0 0 auto !important; font-size: 12px !important; font-weight: 600 !important;',
                    '  color: #475569 !important; white-space: nowrap !important;',
                    '}',
                    '.dp-src-single-title {',
                    '  flex: 1 1 auto !important; min-width: 0 !important; overflow: hidden !important;',
                    '  text-overflow: ellipsis !important; white-space: nowrap !important;',
                    '  font-size: 13px !important; font-weight: 600 !important; color: #0F172A !important;',
                    '}',
                    '.dp-src-badge {',
                    '  flex: 0 0 auto !important; font-size: 10px !important; font-weight: 700 !important;',
                    '  padding: 2px 6px !important; border-radius: 5px !important;',
                    '  background-color: #E2E8F0 !important; color: #334155 !important; border: 1px solid #CBD5E1 !important;',
                    '}',
                    '.dp-src-select {',
                    '  flex: 1 1 auto !important; min-width: 0 !important; max-width: 100% !important;',
                    '  height: 34px !important; padding: 0 8px !important; border-radius: 8px !important;',
                    '  font-size: 13px !important; font-weight: 600 !important;',
                    '  background-color: #FFFFFF !important; color: #0F172A !important; border: 1px solid #94A3B8 !important;',
                    '}',
                    '.dp-src-action {',
                    '  flex: 0 0 auto !important; height: 34px !important; padding: 0 14px !important;',
                    '  border-radius: 8px !important; border: none !important; font-size: 13px !important;',
                    '  font-weight: 600 !important; white-space: nowrap !important;',
                    '  display: inline-flex !important; align-items: center !important; justify-content: center !important;',
                    '}',
                    '.dp-src-action.dp-src-open { background-color: #15803D !important; color: #FFFFFF !important; }',
                    '.dp-src-action.dp-src-request { background-color: #4357C9 !important; color: #FFFFFF !important; }',
                    '.dp-src-action.dp-src-waiting { background-color: #FEF3C7 !important; color: #92400E !important; }'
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
                  '}',
                  '.dp-src-bar {',
                  '  display: flex !important; flex-direction: row !important; flex-wrap: nowrap !important;',
                  '  align-items: center !important; gap: 8px !important; width: 100% !important;',
                  '  box-sizing: border-box !important; white-space: nowrap !important;',
                  '  padding: 6px 12px !important; min-height: 44px !important;',
                  '  background-color: #162033 !important; border-bottom: 1px solid #334155 !important;',
                  '}',
                  '.dp-src-label {',
                  '  flex: 0 0 auto !important; font-size: 12px !important; font-weight: 600 !important;',
                  '  color: #94A3B8 !important; white-space: nowrap !important;',
                  '}',
                  '.dp-src-single-title {',
                  '  flex: 1 1 auto !important; min-width: 0 !important; overflow: hidden !important;',
                  '  text-overflow: ellipsis !important; white-space: nowrap !important;',
                  '  font-size: 13px !important; font-weight: 600 !important; color: #F1F5F9 !important;',
                  '}',
                  '.dp-src-badge {',
                  '  flex: 0 0 auto !important; font-size: 10px !important; font-weight: 700 !important;',
                  '  padding: 2px 6px !important; border-radius: 5px !important;',
                  '  background-color: #1E293B !important; color: #CBD5E1 !important; border: 1px solid #334155 !important;',
                  '}',
                  '.dp-src-select {',
                  '  flex: 1 1 auto !important; min-width: 0 !important; max-width: 100% !important;',
                  '  height: 34px !important; padding: 0 8px !important; border-radius: 8px !important;',
                  '  font-size: 13px !important; font-weight: 600 !important;',
                  '  background-color: #0F172A !important; color: #F1F5F9 !important; border: 1px solid #475569 !important;',
                  '}',
                  '.dp-src-action {',
                  '  flex: 0 0 auto !important; height: 34px !important; padding: 0 14px !important;',
                  '  border-radius: 8px !important; border: none !important; font-size: 13px !important;',
                  '  font-weight: 600 !important; white-space: nowrap !important;',
                  '  display: inline-flex !important; align-items: center !important; justify-content: center !important;',
                  '}',
                  '.dp-src-action.dp-src-open { background-color: #15803D !important; color: #FFFFFF !important; }',
                  '.dp-src-action.dp-src-request { background-color: #4357C9 !important; color: #FFFFFF !important; }',
                  '.dp-src-action.dp-src-waiting { background-color: #334155 !important; color: #FBBF24 !important; }'
                ].join('\n');
              } catch (_) {}
            })();
        """.trimIndent()
    }
}
