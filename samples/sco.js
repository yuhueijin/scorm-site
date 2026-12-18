// 測試用的 SCO：照 SCORM 的方式往上層視窗找 API，接續上次的頁數與 suspend_data，最後一頁做測驗。
// 同一支程式給 1.2 與 2004 用，版本寫在 <html data-scorm="1.2|2004">。
(function () {
  "use strict";
  var is12 = document.documentElement.getAttribute("data-scorm") === "1.2";
  var $ = function (id) { return document.getElementById(id); };

  function findApi(win) {
    var name = is12 ? "API" : "API_1484_11";
    for (var i = 0; win && i < 10; i++) {
      if (win[name]) return win[name];
      if (win.parent === win) break;
      win = win.parent;
    }
    return null;
  }

  var api = findApi(window);
  if (!api) {
    $("who").textContent = "找不到 SCORM API（要從網站的播放器開啟）";
    return;
  }

  var lms = is12
    ? { init: "LMSInitialize", get: "LMSGetValue", set: "LMSSetValue", commit: "LMSCommit", finish: "LMSFinish" }
    : { init: "Initialize", get: "GetValue", set: "SetValue", commit: "Commit", finish: "Terminate" };
  var K = is12
    ? { loc: "cmi.core.lesson_location", status: "cmi.core.lesson_status", raw: "cmi.core.score.raw",
        exit: "cmi.core.exit", name: "cmi.core.student_name", entry: "cmi.core.entry" }
    : { loc: "cmi.location", status: "cmi.completion_status", raw: "cmi.score.raw",
        exit: "cmi.exit", name: "cmi.learner_name", entry: "cmi.entry" };
  function get(k) { return api[lms.get](k); }
  function set(k, v) { return api[lms.set](k, String(v)); }

  api[lms.init]("");
  var pages = Array.prototype.slice.call(document.querySelectorAll("section.page"));
  var data = {};
  try { data = JSON.parse(get("cmi.suspend_data") || "{}"); } catch (e) { data = {}; }
  data.visits = (data.visits || 0) + 1;
  var status = get(K.status);
  var done = status === "completed" || status === "passed";
  var page = parseInt(get(K.loc), 10) || 0;

  $("who").textContent = "學員 " + get(K.name) + "，entry=" + (get(K.entry) || "（空白）") +
    "，第 " + data.visits + " 次開啟";

  function show(i) {
    page = Math.max(0, Math.min(pages.length - 1, i));
    pages.forEach(function (p, n) { p.hidden = n !== page; });
    $("pos").textContent = (page + 1) + " / " + pages.length;
    $("prev").disabled = page === 0;
    $("next").disabled = page === pages.length - 1;
  }

  function save() {
    set(K.loc, page);
    set("cmi.suspend_data", JSON.stringify(data));
    if (!done && get(K.status) !== "failed") set(K.status, "incomplete");
    api[lms.commit]("");
  }

  $("prev").onclick = function () { show(page - 1); save(); };
  $("next").onclick = function () { show(page + 1); save(); };

  document.querySelectorAll("[data-score]").forEach(function (b) {
    b.onclick = function () {
      var score = parseInt(b.getAttribute("data-score"), 10);
      var passed = score >= 80;
      set(K.raw, score);
      if (is12) {
        set("cmi.core.score.min", 0);
        set("cmi.core.score.max", 100);
        set(K.status, passed ? "passed" : "failed");
      } else {
        set("cmi.score.min", 0);
        set("cmi.score.max", 100);
        set("cmi.score.scaled", score / 100);
        set("cmi.success_status", passed ? "passed" : "failed");
        set(K.status, "completed");
      }
      done = passed || !is12;
      data.lastScore = score;
      save();
      $("result").textContent = "已送出：" + score + " 分（" + (passed ? "通過" : "未通過") + "）";
    };
  });

  var finished = false;
  function finish() {
    if (finished) return;
    finished = true;
    set(K.loc, page);
    set("cmi.suspend_data", JSON.stringify(data));
    set(K.exit, done ? (is12 ? "" : "normal") : "suspend");
    api[lms.finish]("");
  }
  window.addEventListener("pagehide", finish);
  $("quit").onclick = function () {
    finish();
    $("who").textContent = "已結束這次學習，可以關閉或切換單元。";
  };

  show(page);
})();
