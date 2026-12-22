async function syncSports(id) {
    if (location.origin !== 'http://tcenter.sdut.edu.cn') return
    const send = data => window.sdutSports.postMessage(JSON.stringify({ id, ...data }))
    const token = localStorage.getItem('token')
    const studentId = localStorage.getItem('studentId')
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
    async function api(path) {
        const response = await fetch('/api/' + path, {
            method: 'GET', redirect: 'error', mode: 'same-origin',
            headers: { Authorization: token, 'Content-Type': 'application/json' }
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
            return {title:name, value:label, subtitle:[a && a.date, a && a.time,
                slots[key + 'CampusName'], a && a.roomName].filter(Boolean).join(' ')}
        }
        const period = [info.dateStart, info.dateEnd].filter(Boolean).join(' 至 ')
        const closed = (date(info.dateStart) && day < date(info.dateStart)) || (date(info.dateEnd) && day > date(info.dateEnd))
        return [
            { title:info.taskName || '体质健康测试', subtitle:period && '开放时间 ' + period },
            closed && {title:'当前不在开放期'}, slots.freeTest && {title:'免测'},
            slot('indoor', '室内'), slot('outside', '室外')
        ].filter(Boolean)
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
        return [
            {title: task.name || '体质健康测试'},
            {title:'总分', value:String(field(score.scoreTotal)), subtitle:'等级 ' + field(score.scoreLevel)},
            ...(score.scoreList || []).map(x => ({
                title:String(field(x.projectName)), subtitle:'成绩 ' + field(x.score1), value:'得分 ' + field(x.score2)
            }))
        ]
    }
    async function read(fn, name) {
        try {
            const rows = await fn()
            return Array.isArray(rows) ? rows : [{title:rows}]
        } catch (error) {
            if (error === login) throw error
            return [{title:name + '同步失败', subtitle:'请检查网络或在官网核对。'}]
        }
    }
    try {
        const [a, b] = await Promise.all([read(booking, '预约'), read(scores, '成绩')])
        if (localStorage.getItem('studentId') !== studentId || localStorage.getItem('token') !== token) throw login
        send({ booking: a, scores: b, time: '同步于 ' + day + ' ' + today.slice(11, 16) + '（北京时间）' })
    } catch (error) { send({ login: error === login }) }
}
