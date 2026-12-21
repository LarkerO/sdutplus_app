// Installed only in the selected provider's own origins. Never read login forms or request headers.
(() => {
  const site = window.sdutLearningSite;
  const domains = { CX: ['chaoxing.com'], ZHS: ['zhihuishu.com','polymas.com'], ETC: ['etcnew.sdut.edu.cn'] }[site];
  const send = rows => {
    for (let i=0; i<rows.length; i+=100)
      sdutLearning.postMessage(JSON.stringify({rows: rows.slice(i,i+100)}));
  };
  const clean = x => String(x ?? '').replace(/<[^>]*>/g,'').replace(/\s+/g,' ').trim().slice(0,240);
  const time = input => {
    const s = clean(input);
    if (/^\d{10,13}$/.test(s)) return +s * (s.length === 10 ? 1000 : 1);
    const m = s.match(/(\d{4})[-/年](\d\d?)[-/月](\d\d?)日?(?:[ T]*(\d\d?):(\d\d))?/);
    if (!m) return null;
    const local = new Date(Date.UTC(+m[1], +m[2]-1, +m[3], +(m[4] ?? 23), +(m[5] ?? 59)));
    if(local.getUTCMonth()+1!==+m[2] || local.getUTCDate()!==+m[3] || +m[5]>59) return null;
    return local.getTime()-8*3600000;
  };
  const absolute = raw => { try { return new URL(raw || location.href, location.href).href; } catch (_) { return ''; } };
  const row = (courseId, course, id, title, kind, state, due, url, progress) => ({
    courseId:clean(courseId), course:clean(course), id:clean(id), title:clean(title),
    kind, state, due:time(due), url:absolute(url), progress:clean(progress)
  });
  const course = (id,name,kind,url,end,p) => row(id,name,id,name,kind,'COURSE',end,url,
    p != null && Number.isFinite(parseFloat(p)) ? parseFloat(p)+'%' : '');
  const routes = {
    CX: /\/(backclazzdata|work\/api\/task)$/i,
    ZHS: /\/(queryShareCourseInfo|queryStudentAICourseList|queryStudentCourse|findNoFinishTaskTotal|taskList|getStudentNoCommitExam|findImportantReminderList)$/,
    ETC: /\/(findStuUnDoHwTaskList|stuUnDoTestTaskList|findOtherUnCommentHwtList)\.do$/
  };
  function accept(raw) {
    try {
      const u = new URL(raw, location.href);
      return u.protocol === 'https:' && !u.port && domains.some(d => u.hostname===d || u.hostname.endsWith('.'+d)) &&
        routes[site].test(u.pathname) ? u : null;
    } catch (_) { return null; }
  }
  function parse(u,j) {
    if (!j || typeof j !== 'object') return;
    const name = u.pathname.split('/').pop();
    const out = [];
    const cid = u.searchParams.get('courseId') || u.searchParams.get('courseid') ||
      new URL(location.href).searchParams.get('courseId');
    if (site === 'CX') {
      for (const ch of j.channelList || []) {
        const c = ch.content?.course?.data?.[0];
        if (c?.name) out.push(course(c.id,c.name,'课程'));
      }
      if (name === 'task' && j.status && Array.isArray(j.data)) for (const t of j.data) {
        const st = t.stuStatus == null ? '' : String(t.stuStatus);
        const peer = +t.evaluation > 0;
        const state = (peer ? st==='4' : ['3','4'].includes(st)) ? 'DONE' :
          +t.taskStatus===2 ? 'CLOSED' : ['0','1','2','5'].includes(st) ? 'OPEN' : 'UNKNOWN';
        out.push(row(t.courseId || cid,t.courseName || courseName(),t.taskId ?? t.id ?? t.workId,t.title,
          peer ? '互评':'作业',state,t.endTime,t.taskUrl));
      }
    } else if (site === 'ZHS') {
      if (j.code != null && ![0,200].includes(+j.code)) return;
      if (name==='queryShareCourseInfo') for (const c of j.result?.courseOpenDtos || [])
        out.push(course(c.courseId || c.recruitId,c.courseName,'共享课',c.linkUrl,c.courseEndTime,c.progress));
      if (name==='queryStudentAICourseList') for (const c of j.rt || [])
        out.push(course(c.courseId || c.id,c.courseName,'AI课',c.linkUrl,c.endTime,c.schedule));
      if (name==='queryStudentCourse') for (const c of j.data?.list || [])
        out.push(course(c.courseId,c.courseName,c.courseType==='shareCourse'?'共享课':'课程'));
      const list = name==='findNoFinishTaskTotal' ? j.data?.list : name==='taskList' ? j.data :
        name==='getStudentNoCommitExam' ? j.rt?.data : name==='findImportantReminderList' ? j.rt : [];
      if (Array.isArray(list)) for (const task of list) {
        const t = typeof task.content==='object' && task.content || task;
        const es = t.examStatus == null ? -1 : +t.examStatus;
        const exam = +task.homeworkType===2 || +t.taskType===2 || name==='getStudentNoCommitExam';
        const late = time(t.latestSubmitTime), end = time(t.endTime || task.endTime);
        const learned = t.taskLeanCountVO;
        const completed = +t.taskType===7 && learned?.needLearnCount!=null && +learned.learnedCount>=+learned.needLearnCount;
        const state = completed || [5,6,11].includes(es) ? 'DONE' : es===7 && !(late>Date.now()) ? 'CLOSED' :
          [1,7,8,10,14].includes(es) || ['findNoFinishTaskTotal','getStudentNoCommitExam'].includes(name) ? 'OPEN' : 'UNKNOWN';
        out.push(row(t.courseId || task.courseId,t.courseName || task.courseName,t.taskId ?? t.id ?? task.id,
          t.taskName || task.title || t.examName,exam?'考试':'作业',state,
          [7,8].includes(es) ? late || (end>Date.now()?end:null) : end,t.linkUrl || task.url));
        out[out.length-1].feed = name==='findNoFinishTaskTotal' && +task.courseType!==3 && !t.taskName ? 'shared' : 'ai';
      }
    } else if (+j.status===1 && j.datas) {
      const d=j.datas, names = new Map((d.courseList || []).map(c=>[String(c.id),c.name || c.coursename]));
      for (const t of [...(d.hwtList||[]),...(d.testList||[])]) {
        const kind = name.includes('Other') ? '互评' : name.includes('Test') ? '测试' : '作业';
        const url = t.courseId ? '/meol/jpk/course/layout/newpage/index.jsp?courseId='+encodeURIComponent(t.courseId) : '/meol/personal.do';
        out.push(row(t.courseId,t.courseName || names.get(String(t.courseId)),t.id,t.title,kind,'OPEN',
          t.deadline || t.expiredTimeStr || t.endDate,url));
        out[out.length-1].feed = 'etc';
      }
    }
    send(out.filter(t=>t.title));
  }
  function courseName() {
    return clean(document.querySelector('[data-course-name],.courseName,.course-name,.course_title')?.textContent);
  }
  function scan() {
    const out = [];
    for (const el of document.querySelectorAll('li,.task-item,.homework-item,.exam-item,tr')) {
      if (el.tagName==='LI' && !el.hasAttribute('aria-label') && !el.querySelector('.right-content,.status')) continue;
      const text = clean(el.innerText);
      if (!text || text.length>220 || !/截止|剩余|已交|已提交|待提交|已完成|待完成|未提交|已批阅|已交卷|待批阅|已结束|已过期|待互评|未完成|未交/.test(text)) continue;
      const label = el.getAttribute('aria-label') || '';
      const title = clean(label.split(';')[0] || el.querySelector('.overHidden2,.title,.task-name,.fl,p,a')?.textContent);
      if (!title) continue;
      const state = /已完成|已提交|已交卷|已交|待批阅|已批阅/.test(text) ? 'DONE' :
        /已截止|已过期|已结束/.test(text)?'CLOSED':/待提交|待完成|未提交|未完成|未交|待互评/.test(text)?'OPEN':'UNKNOWN';
      const kind = /考试|exam/i.test(location.pathname+text)?'考试':/测试|test/i.test(location.pathname+text)?'测试':'作业';
      const due = clean(el.querySelector('.time,.deadline')?.textContent || (text.includes('截止') ? text.split('截止').pop() : ''));
      out.push(row(el.dataset.courseId || new URL(location.href).searchParams.get('courseId'),courseName(),
        el.dataset.taskId || el.dataset.id,title,kind,state,due,el.querySelector('a[href]')?.href));
    }
    send(out);
  }
  const sendXHR=XMLHttpRequest.prototype.send;
  XMLHttpRequest.prototype.send=function() {
    this.addEventListener('load',()=>{
      const u=accept(this.responseURL);
      if (!u) return;
      try { parse(u,this.responseType==='json'?this.response:JSON.parse(this.responseText)); } catch (_) {}
    }, {once:true});
    return sendXHR.apply(this,arguments);
  };
  const original=window.fetch;
  window.fetch=function() {
    const r=original.apply(this,arguments);
    r.then(res=>{ const u=accept(res.url); if(u) return res.clone().json().then(j=>parse(u,j)); }).catch(()=>{});
    return r;
  };
  // Course lists may be embedded in the platform's desktop shell. Only exchange
  // a fixed read signal with the parent; records always go through the native origin check.
  function readPage() {
    scan();
    for (const frame of document.querySelectorAll('iframe')) {
      frame.contentWindow?.postMessage('sdut-read-list', '*');
    }
  }
  window.addEventListener('message', event => {
    if (window===window.top || event.source!==window.parent || event.data!=='sdut-read-list') return;
    const origin = new URL(event.origin);
    if (origin.protocol==='https:' && !origin.port &&
        domains.some(d=>origin.hostname===d || origin.hostname.endsWith('.'+d))) readPage();
  });
  window.sdutReadTasks=()=>{
    readPage();
    if(site==='ETC' && location.hostname==='etcnew.sdut.edu.cn') {
      for(const p of ['hw/stu/findStuUnDoHwTaskList.do','stuUnDoTestTaskList.do','hw/stu/findOtherUnCommentHwtList.do'])
        fetch('/mobile/'+p,{method:'POST',body:new URLSearchParams(),credentials:'same-origin',redirect:'error'}).catch(()=>{});
    }
  };
})();
