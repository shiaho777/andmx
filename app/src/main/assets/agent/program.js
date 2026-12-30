(function (body, input, seed) {
    function run() {
        let serial = 0
        const pending = new Map()
        const send = self.postMessage.bind(self)
        const state = Object.create(null)
        let started = false
        function key(k) {
            if (typeof k !== 'string' || !/^[a-zA-Z0-9_-]{1,40}$/.test(k)) throw Error('Invalid store key')
            return k
        }
        function store(k, value) {
            if (value === undefined) delete state[key(k)]
            else state[key(k)] = JSON.parse(JSON.stringify(value))
            if (Object.keys(state).length > 24 || JSON.stringify(state).length > 65536) throw Error('Session storage limit')
        }
        function load(k) {
            const value = state[key(k)]
            return value === undefined ? undefined : JSON.parse(JSON.stringify(value))
        }
        function tool(name, input) {
            if (++serial > 24) throw Error('Too many calls')
            return new Promise((resolve, reject) => {
                const id = serial
                pending.set(id, {resolve, reject})
                send({id, name, input})
            })
        }
        self.onmessage = async ({data}) => {
            if (started) {
                for (const row of data) {
                    const p = pending.get(row.id)
                    if (!p) continue
                    pending.delete(row.id)
                    if (row.error) p.reject(Error(row.output))
                    else p.resolve(row.output)
                }
                return
            }
            started = true
            try {
                Object.assign(state, data.seed)
                const AsyncFunction = Object.getPrototypeOf(async function () {}).constructor
                const fn = new AsyncFunction('tool', 'input', 'store', 'load', '"use strict";\n' + data.body)
                const output = await fn(tool, data.input, store, load)
                if (pending.size) throw Error('Await all calls')
                send({done: true, output: output === undefined ? null : output, state})
            } catch (e) {
                send({error: String(e).slice(0, 512)})
            }
        }
        send({ready: true})
    }
    const src = URL.createObjectURL(new Blob(['(' + run.toString() + ')()'], {type: 'text/javascript'}))
    const worker = new Worker(src)
    const queue = []
    let ready = false
    function stop(error) {
        worker.terminate()
        queue.splice(0, queue.length, {error})
    }
    worker.onerror = e => stop(String(e.message || 'Worker unavailable'))
    worker.onmessage = ({data}) => {
        try {
            if (!ready && data.ready) {
                ready = true
                URL.revokeObjectURL(src)
                worker.postMessage({body, input, seed})
                return
            }
            if (queue.length >= 25 || JSON.stringify(data).length > (data.done ? 85000 : 8192)) stop('Program data limit')
            else queue.push(data)
        } catch (e) { stop('Invalid program result') }
    }
    const started = performance.now()
    window.pollProgram = rows => {
        if (!ready && !queue.length && performance.now() - started > 5000) stop('Worker startup timed out')
        if (rows.length) worker.postMessage(rows)
        return queue.splice(0)
    }
    return true
})
