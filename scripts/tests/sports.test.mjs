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
        ...override
    }
    let report
    await vm.runInNewContext('(' + script + ')("fixture")', {
        Date: class extends Date { static now() { return Date.parse('2026-12-19T16:00:00Z') } },
        location: { origin: 'http://tcenter.sdut.edu.cn', hash },
        localStorage: { getItem: key => key },
        window: { sdutSports: { postMessage: data => { report = JSON.parse(data) } } },
        fetch: async (url, opts) => {
            assert.equal(opts.redirect, 'error')
            const result = fixtures[url.split('?')[0].split('/').pop()]
            if (result === 401) return { status: 401 }
            if (result === undefined) throw Error()
            return { ok: true, json: async () => ({ status: 1, result }) }
        }
    })
    return report
}

test('预约分室内外，成绩保留零分和缺项', async () => {
    const data = await read()
    assert.equal(data.booking[1].value, '已预约，测试未开始')
    assert.equal(data.booking[1].subtitle, '测试馆')
    assert.equal(data.booking[2].value, '未预约')
    assert.deepEqual(data.scores[1], {title:'总分', value:'85', subtitle:'等级 良好'})
    assert.deepEqual(data.scores[2], {title:'跳远', subtitle:'成绩 —', value:'得分 0'})
    assert.equal(data.runs, undefined)
})
test('预约未开放不阻断成绩', async () => {
    const data = await read({ student: null })
    assert.match(data.booking[0].title, /未开放/)
    assert.match(data.scores[1].value, /85/)
})
test('登录页或任一请求过期时拒绝导入', async () => {
    assert.equal((await read({}, '#/login')).login, true)
    assert.equal((await read({ detail: 401 })).login, true)
})
