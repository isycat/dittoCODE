"""Every thread of a dump with the names of ditto-ide.dll's functions on its stack, which a debugger can't give: the names are in the
library's own symbol table, not in a .pdb. Usage: names.py <dump> <ditto-ide.dll of the same build> [<thread id, hex>]
It takes each address on the stack that stands right after a call, so a few left over from calls that have ended are among them."""
import struct, sys, bisect, re
dump = open(sys.argv[1], "rb").read(); dll = open(sys.argv[2], "rb").read(); only = int(sys.argv[3], 16) if len(sys.argv) > 3 else None
u = lambda f, at, of=dump: struct.unpack_from("<" + f, of, at)
pe = u("I", 0x3c, dll)[0]; count, stamp, table, symbols, optional = u("HIIIH", pe + 6, dll)
sections = [u("IIII", pe + 24 + optional + 40 * i + 8, dll) for i in range(count)]  # size, address, size in the file, place in the file
strings = table + 18 * symbols; found = {}; i = 0
while i < symbols:
    at = table + 18 * i; value, section, kind, storage, more = u("IhHBB", at + 8, dll)
    if section > 0 and kind == 0x20:
        zero, far = u("II", at, dll); start = strings + far if zero == 0 else at; end = dll.index(b"\0", start) if zero == 0 else at + 8
        found[sections[section - 1][1] + value] = dll[start:end].rstrip(b"\0").decode(errors="replace")
    i += 1 + more
starts = sorted(found)
def called(rva):  # the address after a call: E8 and four bytes, or FF /2 in one of its lengths
    for size, address, held, place in sections:
        if address + 7 <= rva < address + size:
            b = dll[place + rva - address - 7:place + rva - address]; return len(b) == 7 and (b[2] == 0xE8 or any(b[k] == 0xFF and b[k + 1] >> 3 & 7 == 2 for k in range(6)))
    return False
streams = {}; n, directory = u("II", 8)
for i in range(n): kind, size, at = u("III", directory + 12 * i); streams[kind] = at
modules = []
for i in range(u("I", streams[4])[0]):
    base, size, check, made, name = u("QIIII", streams[4] + 4 + 108 * i); modules.append((base, size, made, dump[name + 4:name + 4 + u("I", name)[0]].decode("utf-16le").split("\\")[-1]))
ours = next((m for m in modules if m[3].lower() == "ditto-ide.dll" and m[1] > 20 << 20), None)
if not ours: sys.exit("ditto-ide.dll is not in the dump")
if u("I", pe + 80, dll)[0] != ours[1] or stamp != ours[2]: sys.exit("this ditto-ide.dll is of another build")
def where(a):
    for base, size, made, name in modules:
        if base <= a < base + size: return name, a - base
for i in range(u("I", streams[3])[0]):
    tid, suspended, group, priority, teb, stack, size, at, contextSize, context = u("IIIIQQIIII", streams[3] + 4 + 48 * i)
    if only not in (None, tid): continue
    rsp, rip = u("Q", context + 0x98)[0], u("Q", context + 0xF8)[0]; print("thread %x at %s" % (tid, "%s+%x" % where(rip) if where(rip) else hex(rip)))
    for place in range(max(0, (rsp - stack) // 8 * 8), size - 7, 8):
        a = u("Q", at + place)[0]
        if ours[0] <= a < ours[0] + ours[1] and called(a - ours[0]):
            k = bisect.bisect_right(starts, a - ours[0] - 1) - 1
            if k >= 0: print("  %x %s+%x" % (a - ours[0], found[starts[k]], a - ours[0] - starts[k]))
