import test from 'node:test'
import assert from 'node:assert/strict'
import vm from 'node:vm'
import { readFileSync } from 'node:fs'

const script = readFileSync(new URL('../../app/src/main/assets/sports.js', import.meta.url), 'utf8')
async function read(override = {}, hash = '') {
    const fixtures = {
        student: { taskId: 1 },
        now: { indoor: { roomName: '测试馆' } },
        state: { indoorState: 1, outsideState: 0 },
        list: [{ value: 2026 }],
        'task-list': [{ id: 1 }],
        detail: { scoreList: [{ scoreTotal: 85, scoreLevel: '良好', scoreList: [{ projectName: '跳远', score2: 0 }] }] },
        'exerciseTask-list': [{ id: 1, schoolId: 2, name: '锻炼' }],
        'tiyuTask-list': [{ id: 3, type: '跑步' }],
        'tiyuCourse-detail-list': [{ weekList: [{ completeCode: true }, { completeCode: 'false', cut: 0 }] }],
        ...override
    }
    let report
    await vm.runInNewContext('(' + script + ')("fixture")', {
        Date: class extends Date { static now() { return Date.parse('2026-12-19T16:00:00Z') } },
        location: { origin: 'https://tcenter.sdut.edu.cn', hash },
        localStorage: { getItem: key => key },
        window: { sdutSports: { postMessage: data => { report = JSON.parse(data) } } },
        fetch: async (url, opts) => {
            assert.equal(opts.redirect, 'error')
            const result = fixtures[url.split('?')[0].split('/').pop()]
            if (result === 401) return { status: 401 }
            if (result === undefined) throw Error()
            return { ok: true, json: async () => ({ status: 1, result, weekTimeMap: [
                { start: '2026-12-07', end: '2026-12-13' },
                { start: '2026-12-14', end: '2026-12-20' }
            ] }) }
        }
    })
    return report
}

test('预约分室内外，成绩保留零分和缺项，按北京时间包含截止日', async () => {
    const data = await read()
    assert.match(data.booking, /室内.*已预约.*测试馆\n室外.*未预约/)
    assert.match(data.scores, /85.*良好\n跳远.*成绩 —.*得分 0/)
    assert.match(data.runs, /本周未达标.*累计达标 1 周/)
})
test('未开放与跑步模块缺失不阻断成绩', async () => {
    const data = await read({ student: null, 'exerciseTask-list': undefined })
    assert.match(data.booking, /未开放/)
    assert.match(data.runs, /同步失败/)
    assert.match(data.scores, /85/)
})
test('登录页或任一请求过期时拒绝导入', async () => {
    assert.equal((await read({}, '#/login')).login, true)
    assert.equal((await read({ detail: 401 })).login, true)
})
