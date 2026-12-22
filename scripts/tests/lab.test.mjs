import test from 'node:test'
import assert from 'node:assert/strict'
import vm from 'node:vm'
import { readFileSync } from 'node:fs'

const source = readFileSync(new URL('../../app/src/main/java/cn/bg7qvu/sdutplus/ui/screen/LabPortal.kt', import.meta.url), 'utf8')
const script = source.split('val timetableObserver = """')[1].split('"""')[0]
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
