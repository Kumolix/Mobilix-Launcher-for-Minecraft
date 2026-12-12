#!/usr/bin/env python3
"""Генерирует native/sdl3_stubs.inc: заглушки для всех функций SDL3 API, которых нет в native/sdl3.c.
Использование: gen_sdl3_stubs.py <каталог include/SDL3> native/sdl3.c native/sdl3_stubs.inc
LWJGL при загрузке класса ищет адреса ВСЕХ функций класса, поэтому не хватает ни одной нельзя."""
import re, sys, glob, os
inc, impl, out = sys.argv[1:4]
have = set(re.findall(r'^EXPORT\s[^;{(]*?\b(SDL_\w+)\s*\(', open(impl, encoding='utf-8').read(), re.M))
pat = re.compile(r'extern\s+(?:SDL_\w+(?:\([^)]*\))?\s+)*?SDL_DECLSPEC\s+(?P<ret>[^;(]*?)\s*SDLCALL\s+(?P<name>SDL_\w+)\s*\(', re.S)
funcs = {}
for f in sorted(glob.glob(os.path.join(inc, 'SDL_*.h'))):
    for m in pat.finditer(open(f, encoding='utf-8').read()):
        ret = ' '.join(m.group('ret').replace('SDL_MALLOC', '').replace('SDL_ALLOC_SIZE', '').split())
        funcs[m.group('name')] = ret
TRUE_PREFIX = ('SDL_Set', 'SDL_Show', 'SDL_Hide', 'SDL_Raise', 'SDL_Start', 'SDL_Stop', 'SDL_Enable', 'SDL_Disable', 'SDL_Add', 'SDL_Remove',
               'SDL_Update', 'SDL_Flash', 'SDL_Sync', 'SDL_Maximize', 'SDL_Minimize', 'SDL_Restore', 'SDL_Warp', 'SDL_Capture', 'SDL_Register',
               'SDL_Unregister', 'SDL_Reset', 'SDL_Clear', 'SDL_Lock', 'SDL_Unlock', 'SDL_Pump', 'SDL_Push', 'SDL_Flush', 'SDL_Run', 'SDL_Open',
               'SDL_Close', 'SDL_Wait', 'SDL_Init', 'SDL_Quit', 'SDL_Destroy', 'SDL_Log', 'SDL_Play', 'SDL_Pause', 'SDL_Resume', 'SDL_Bind', 'SDL_Unbind')
lines = ['// Сгенерировано tools/gen_sdl3_stubs.py, не править вручную', '']
n = 0
for name in sorted(funcs):
    if name in have: continue
    ret = funcs[name]
    if ret == 'void': body, rt = '', 'void'
    elif '*' in ret: body, rt = 'return 0;', 'void*'
    elif ret == 'bool': body, rt = ('return true;' if name.startswith(TRUE_PREFIX) else 'return false;'), 'bool'
    elif ret == 'float': body, rt = 'return 0.0f;', 'float'
    elif ret == 'double': body, rt = 'return 0.0;', 'double'
    elif re.fullmatch(r'(const\s+)?[A-Za-z_]\w*', ret) and ret.startswith(('SDL_FPoint', 'SDL_FRect', 'SDL_Rect', 'SDL_Point', 'SDL_Color', 'SDL_FColor', 'SDL_GUID', 'SDL_DateTime')):
        # структуры по значению: нулевой результат через compound literal не нужен, такие функции нам не требуются
        continue
    else: body, rt = 'return 0;', 'uintptr_t'
    lines.append('EXPORT %s %s(void) { %s }' % (rt, name, body))
    n += 1
open(out, 'w', encoding='utf-8').write('\n'.join(lines) + '\n')
print('stubs:', n, 'implemented:', len(have), 'api:', len(funcs))
