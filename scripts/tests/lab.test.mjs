import test from 'node:test'
import assert from 'node:assert/strict'
import vm from 'node:vm'
import { readFileSync } from 'node:fs'

const source = readFileSync(new URL('../../app/src/main/java/cn/bg7qvu/sdutplus/ui/screen/LabPortal.kt', import.meta.url), 'utf8')
const script = source.split('val timetableObserver = """')[1].split('"""')[0].replace('__TERM__', JSON.stringify('2026-2027-1'))
test('实验教学同源子页面读取 records 与顶层总数，仅保留课表字段', () => {
    const origin = 'https://syjxgl.sdut.edu.cn'
    const location = { origin, href: origin + '/TEACH/' }
    let message
    class Request {
        open(method, url) { this.responseURL = new URL(url, location.href).href }
        addEventListener(event, handler) { this.load = handler }
        send() { this.load?.() }
    }
    vm.runInNewContext(script, { location, URL, XMLHttpRequest: Request, window: { top: { location } },
        sdutLabs: { postMessage: data => { message = JSON.parse(data) } } })
    const xhr = new Request()
    xhr.open('post', '/teach/teach/stuTime/listStuTimePage')
    xhr.responseText = JSON.stringify({ code: '200', total: 3, result: { total: 0, records: [{ week: 2, extra: 'omit' }] } })
    xhr.send(JSON.stringify({ currpage: 1, pagesize: 1, yearterm: '2026-2027-1' }))
    assert.equal(message.total, 3)
    assert.deepEqual(message.rows, [{ week: 2 }])
})

test('登录后自动读取连续两页，学期固定且不筛课程', async () => {
    const origin = 'https://syjxgl.sdut.edu.cn'
    const location = { origin, href: origin + '/' }
    const messages = []
    let check
    class Request {
        open(method, url) { this.responseURL = new URL(url, location.href).href }
        addEventListener(event, handler) { this.load = handler }
        send() { this.load() }
    }
    const client = { request({method, url, data}) {
        const xhr = new Request()
        xhr.open(method, '/teach' + url)
        xhr.responseText = JSON.stringify({code:200, result:{total:101,
            list:Array(data.currpage === 1 ? 100 : 1).fill({week:2})}})
        xhr.send(JSON.stringify(data))
    }}
    const require = Object.assign(() => ({a:client}), {m:{'3d29':true}})
    const window = {location, setInterval(fn) { check = fn }, clearInterval() {},
        webpackJsonp:{push([, modules]) { Object.values(modules)[0](null,null,require) }}}
    window.top = window
    vm.runInNewContext(script, {window,location,URL,XMLHttpRequest:Request,setTimeout,clearTimeout,
        sessionStorage:{getItem:()=>'fixture'},sdutLabs:{postMessage:data=>messages.push(JSON.parse(data))}})
    check()
    await new Promise(resolve => setImmediate(resolve))
    const pages = messages.filter(x => x.query)
    assert.deepEqual(pages.map(x => x.query.currpage), [1,2])
    assert.ok(pages.every(x => x.automatic && x.query.yearterm === '2026-2027-1' && x.query.course_id === ''))
})
