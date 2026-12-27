/*
 * Huabi Lens landing page behaviour.
 * No dependencies, no network calls, no cookies and no tracking.
 *
 * - Resolves download, releases, source and contact links from site/config.js
 *   or, when no override is set, from a *.github.io/<repository>/ address.
 * - Keeps the footer year current and fills absolute social meta URLs.
 */
(function () {
  "use strict";

  var root = document.documentElement;

  function cleanString(value) {
    return typeof value === "string" ? value.trim() : "";
  }

  function safeHttpUrl(value) {
    var raw = cleanString(value);
    if (!raw) {
      return "";
    }
    try {
      var parsed = new URL(raw);
      if (parsed.protocol === "https:" || parsed.protocol === "http:") {
        return parsed.href;
      }
    } catch (error) {
      /* Ignore malformed overrides and fall back to the defaults. */
    }
    return "";
  }

  function detectPagesRepository() {
    var host = window.location.hostname.toLowerCase();
    var suffix = ".github.io";
    if (host.length <= suffix.length || host.slice(-suffix.length) !== suffix) {
      return null;
    }
    var owner = host.slice(0, -suffix.length);
    if (!/^[a-z0-9](?:[a-z0-9-]*[a-z0-9])?$/i.test(owner)) {
      return null;
    }
    var segments = window.location.pathname.split("/").filter(Boolean);
    var repo = segments.length ? segments[0] : host;
    try {
      repo = decodeURIComponent(repo);
    } catch (error) {
      return null;
    }
    if (!/^[A-Za-z0-9._-]+$/.test(repo) || repo === "." || repo === "..") {
      return null;
    }
    return { owner: owner, repo: repo };
  }

  function resolveSiteLinks() {
    var config = (typeof window.HUABI_SITE === "object" && window.HUABI_SITE) || {};
    var pagesRepo = detectPagesRepository();
    var pagesBase = pagesRepo
      ? "https://github.com/" + pagesRepo.owner + "/" + pagesRepo.repo
      : "";

    var downloadUrl = "";
    var releasesUrl = "";
    var configuredDownload = safeHttpUrl(config.downloadUrl);
    var configuredReleases = safeHttpUrl(config.releasesUrl);

    if (configuredReleases) {
      var trimmed = configuredReleases.replace(/\/+$/, "");
      if (/\/releases$/.test(trimmed)) {
        downloadUrl = configuredDownload || trimmed + "/latest";
        releasesUrl = trimmed;
      } else {
        downloadUrl = configuredDownload || trimmed;
        releasesUrl = trimmed.replace(/\/releases\/latest$/, "/releases");
        if (releasesUrl === trimmed && /\/releases\/latest\?/.test(trimmed)) {
          releasesUrl = trimmed.replace(/\/latest(\?)/, "$1");
        }
      }
    } else if (configuredDownload) {
      downloadUrl = configuredDownload;
    } else if (pagesBase) {
      downloadUrl = pagesBase + "/releases/latest";
      releasesUrl = pagesBase + "/releases";
    }

    var sourceUrl = safeHttpUrl(config.sourceUrl) || pagesBase;
    var email = cleanString(config.supportEmail).replace(/^mailto:/i, "");
    var contactUrl = /^[^\s@<>()",;:]+@[^\s@<>()",;:]+\.[^\s@<>()",;:]+$/.test(email)
      ? "mailto:" + email + "?subject=" + encodeURIComponent("Huabi Lens")
      : "";

    return {
      download: downloadUrl,
      releases: releasesUrl,
      source: sourceUrl,
      contact: contactUrl
    };
  }

  function setLinks(selector, url, fallbackHref) {
    var links = document.querySelectorAll(selector);
    for (var i = 0; i < links.length; i += 1) {
      var link = links[i];
      if (url) {
        link.setAttribute("href", url);
        link.hidden = false;
      } else if (fallbackHref) {
        link.setAttribute("href", fallbackHref);
      } else {
        link.hidden = true;
      }
    }
  }

  function applyLinks() {
    var links;
    try {
      links = resolveSiteLinks();
    } catch (error) {
      links = { download: "", releases: "", source: "", contact: "" };
    }

    setLinks('[data-link="download"]', links.download, "#install");
    setLinks('[data-link="releases"]', links.releases, "");
    setLinks('[data-link="source"]', links.source, "");
    setLinks('[data-link="contact"]', links.contact, "");

    if (links.download) {
      root.removeAttribute("data-download");
    } else {
      root.setAttribute("data-download", "unavailable");
    }

    var notes = document.querySelectorAll("[data-download-note]");
    for (var i = 0; i < notes.length; i += 1) {
      notes[i].hidden = Boolean(links.download);
    }

    var releaseMentions = document.querySelectorAll("[data-releases-mention]");
    for (var j = 0; j < releaseMentions.length; j += 1) {
      releaseMentions[j].hidden = !links.releases;
    }
  }

  function updateYear() {
    var year = String(new Date().getFullYear());
    var nodes = document.querySelectorAll("[data-year]");
    for (var i = 0; i < nodes.length; i += 1) {
      nodes[i].textContent = year;
    }
  }

  function setMeta(attribute, key, value) {
    if (!value) {
      return;
    }
    var selector = 'meta[' + attribute + '="' + key + '"]';
    var element = document.head.querySelector(selector);
    if (!element) {
      element = document.createElement("meta");
      element.setAttribute(attribute, key);
      document.head.appendChild(element);
    }
    element.setAttribute("content", value);
  }

  function absoluteUrl(path) {
    try {
      return new URL(path, document.baseURI).href;
    } catch (error) {
      return "";
    }
  }

  function applySocialMetadata() {
    var pageUrl = absoluteUrl("./");
    var imageUrl = absoluteUrl("assets/og-card.png");
    setMeta("property", "og:url", pageUrl);
    setMeta("property", "og:image", imageUrl);
    setMeta("name", "twitter:image", imageUrl);

    var canonical = document.getElementById("canonical-link");
    if (canonical && pageUrl) {
      canonical.setAttribute("href", pageUrl);
    }
  }

  function init() {
    applyLinks();
    updateYear();
    applySocialMetadata();
  }

  if (document.readyState === "loading") {
    document.addEventListener("DOMContentLoaded", init);
  } else {
    init();
  }
})();
