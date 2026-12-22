async function syncSports(id) {
    if (!['https://tcenter.sdut.edu.cn', 'http://tcenter.sdut.edu.cn'].includes(location.origin)) return
    const send = data => window.sdutSports.postMessage(JSON.stringify({ id, ...data }))
    const token = localStorage.getItem('token')
    const studentId = localStorage.getItem('studentId')
    const creatorId = localStorage.getItem('userId')
    if (!token || !studentId || /#\/(login|islogin|wxLogin)/i.test(location.hash)) return send({ login: true })
    const login = new Error('login')
    const today = new Date(Date.now() + 8 * 3600000).toISOString()
    const day = today.slice(0, 10)
    const date = value => {
        if (/^\d{10}(\d{3})?$/.test(value)) {
            const millis = Number(value) * (String(value).length === 10 ? 1000 : 1)
            return new Date(millis + 8 * 3600000).toISOString().slice(0, 10)
        }
        const match = /^(\d{4})[-/](\d{1,2})[-/](\d{1,2})/.exec(value)
        return match && [match[1], match[2].padStart(2, '0'), match[3].padStart(2, '0')].join('-')
    }
    const list = value => {
        if (!Array.isArray(value)) throw Error()
        return value
    }
    async function api(path, body) {
        const response = await fetch('/api/' + path, {
            method: body ? 'POST' : 'GET', redirect: 'error', mode: 'same-origin',
            headers: { Authorization: token, 'Content-Type': 'application/json' },
            body: JSON.stringify(body)
        })
        if (response.status === 401) throw login
        const data = await response.json()
        if (+data.status === 401) throw login
        if (!response.ok || +data.status !== 1) throw Error()
        return data
    }
    async function booking() {
        const info = (await api('tzjc/task/student')).result
        if (!info || !info.taskId) return '当前未开放体测预约，请留意官网通知。'
        const [now, state] = await Promise.all([
            api('tzjc/testappointment/apply/now'),
            api('tzjc/testappointment/student/state?taskId=' + encodeURIComponent(info.taskId))
        ])
        const slots = now.result || {}
        if (!state.result && !slots.indoor && !slots.outside && !slots.freeTest) throw Error()
        const labels = { 0: '未预约', 1: '已预约，测试未开始', 3: '测试已完成', 4: '正在测试' }
        function slot(key, name) {
            const a = slots[key]
            const code = state.result && state.result[key + 'State']
            const label = labels[code] || (a ? '已预约' : '状态未知，请在官网核对')
            return [name, label, a && a.date, a && a.time, slots[key + 'CampusName'], a && a.roomName].filter(Boolean).join(' · ')
        }
        const period = [info.dateStart, info.dateEnd].filter(Boolean).join(' 至 ')
        const closed = (date(info.dateStart) && day < date(info.dateStart)) || (date(info.dateEnd) && day > date(info.dateEnd))
        return [info.taskName, period && '开放时间 ' + period, closed && '当前不在开放期', slots.freeTest && '免测',
            slot('indoor', '室内'), slot('outside', '室外')].filter(Boolean).join('\n')
    }
    async function scores() {
        const empty = '暂未公布体测成绩，请稍后再查。'
        const year = list((await api('basic/school/year/list')).result)[0]
        if (!year) return empty
        const query = '?year=' + encodeURIComponent(year.value)
        const task = list((await api('basic/school/year/task-list' + query)).result)[0]
        if (!task) return empty
        const detail = (await api('tzjc/score/detail' + query + '&taskId=' + encodeURIComponent(task.id))).result
        const score = detail && list(detail.scoreList)[0]
        if (!score) return empty
        const field = x => x == null || x === '' ? '—' : x
        return [task.name, '总分 ' + field(score.scoreTotal) + ' · 等级 ' + field(score.scoreLevel),
            ...(score.scoreList || []).map(x => field(x.projectName) + ' · 成绩 ' + field(x.score1) + ' · 得分 ' + field(x.score2))
        ].filter(Boolean).join('\n')
    }
    async function runs() {
        if (!creatorId) throw Error()
        const post = (path, params) => api('exercise/score/' + path, params)
        const tasks = list((await post('exerciseTask-list', { studentId, creatorId })).result)
        const lines = []
        for (const task of tasks) {
            const base = { taskId: task.id, schoolId: task.schoolId }
            const items = list((await post('tiyuTask-list', { ...base, creatorId })).result)
            for (const item of items) {
                const title = [task.name, item.type].filter(Boolean).join(' · ')
                try {
                    const data = await post('tiyuCourse-detail-list', { ...base, tiyuId: item.id })
                    const weeks = list(data.result[0].weekList)
                    if (!weeks.length) throw Error()
                    const index = (data.weekTimeMap || []).findIndex(t => t && date(t.start) && date(t.end) &&
                        date(t.start) <= day && day <= date(t.end))
                    const current = weeks[index]
                    const ok = w => w && String(w.completeCode) === 'true'
                    const status = ok(current) ? '本周已达标' : current && String(current.completeCode) === 'false'
                        ? '本周未达标' : '暂无本周数据'
                    lines.push([title, status, current && current.cut != null ? String(current.cut) : '',
                        '累计达标 ' + weeks.filter(ok).length + ' 周'].filter(Boolean).join(' · '))
                } catch (error) {
                    if (error === login) throw error
                    lines.push(title + ' · 暂无明细，请在官网核对')
                }
            }
        }
        return lines.join('\n') || '暂无跑步项目，请在官网核对锻炼任务。'
    }
    async function read(fn, name) {
        try { return await fn() } catch (error) {
            if (error === login) throw error
            return name + '同步失败，请检查网络或在官网核对。'
        }
    }
    try {
        const [a, b, c] = await Promise.all([read(booking, '预约'), read(scores, '成绩'), read(runs, '跑步')])
        if (localStorage.getItem('studentId') !== studentId || localStorage.getItem('token') !== token) throw login
        send({ booking: a, scores: b, runs: c, time: '同步于 ' + day + ' ' + today.slice(11, 16) + '（北京时间）' })
    } catch (error) { send({ login: error === login }) }
}
