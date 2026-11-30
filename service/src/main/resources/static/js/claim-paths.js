// Claims are addressed by claims path pointers (OpenID4VP 1.0, 7.1), arrays of names, indices and null:
// ["address", "street_address"], ["nationalities", null], and for an ISO mdoc [namespace, dataElementIdentifier].

// A stable key of a path, e.g. for selections, Vue keys and comparisons
export function pathKey(path) {
    return JSON.stringify(path)
}

export function samePath(a, b) {
    return a != null && b != null && pathKey(a) === pathKey(b)
}

// A readable form of a path: "address › street_address", "nationalities › [*]", "degrees › [0] › type"
export function formatPath(path) {
    return (path || []).map(segment =>
        segment === null ? '[*]' : typeof segment === 'number' ? `[${segment}]` : segment
    ).join(' › ')
}
