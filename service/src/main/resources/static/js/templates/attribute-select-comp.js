import {formatPath, pathKey} from '../claim-paths.js'

export default {
    props: {
        credential: {}
    },
    emits: [
        'updateAttribute'
    ],
    computed: {
        // ISO mdoc elements are always individually disclosable; SD-JWT claims only when the scheme marks them
        // as selectively disclosable (sd). Everything else is presented all-or-nothing (the v-else branch).
        selectable() {
            return this.isMdoc || this.credential.sd === true
        },
        isMdoc() {
            return this.credential.representation?.value === 'ISO_MDOC'
        },
        // The claims depth-first, each under the claim it is nested in (its parent path, as the type metadata
        // structure it, e.g. ["address", "street_address"] under ["address"]), with its nesting depth.
        rows() {
            const items = this.credential.attributes || []
            const children = new Map()
            const roots = []
            const known = new Set(items.map(item => pathKey(item.path)))
            for (const item of items) {
                const parentKey = item.parent ? pathKey(item.parent) : null
                if (parentKey && known.has(parentKey)) {
                    if (!children.has(parentKey)) children.set(parentKey, [])
                    children.get(parentKey).push(item)
                } else {
                    roots.push(item)
                }
            }
            const rows = []
            const visit = (item, depth) => {
                rows.push({item, depth})
                for (const child of children.get(pathKey(item.path)) || []) visit(child, depth + 1)
            }
            roots.forEach(item => visit(item, 0))
            return rows
        }
    },
    methods: {
        key(item) {
            return this.credential.uid + '-' + pathKey(item.path)
        },
        // The path below its parent, or for an mdoc the data element identifier, its name space being in the title
        shownPath(item) {
            if (this.isMdoc && item.path.length === 2) return item.path[1]
            return formatPath(item.path.slice(item.parent ? item.parent.length : 0))
        },
        fullPath(item) {
            return formatPath(item.path)
        },
        indent(depth) {
            return {marginLeft: `${depth * 1.5}rem`}
        }
    },
    template: `
<p v-if="credential.attributes.length == 0">Please select a Credential Type.</p>
<template v-else-if="selectable">
    <div v-for="row in rows"
         :key="key(row.item)"
         :title="fullPath(row.item)"
         :style="indent(row.depth)"
         class="form-check">
        <input class="attributes form-check-input"
               type="checkbox"
               :name="credential.uid + '-attributes'"
               :checked="row.item.isSelected"
               @click="$emit('updateAttribute', row.item)">
        <label class="form-check-label">
            {{ row.item.label }} <span class="text-primary font-monospace">{{ shownPath(row.item) }}</span>
        </label>
    </div>
</template>
<div v-else>
    <p>For this credential, attributes can not be selectively disclosed.</p>
    <ul class="list-group list-group-flush">
        <li class="list-group-item" v-for="row in rows" :key="key(row.item)" :style="indent(row.depth)">
            {{ row.item.label }} <span class="text-primary font-monospace">{{ shownPath(row.item) }}</span>
        </li>
    </ul>
</div>
`
}
