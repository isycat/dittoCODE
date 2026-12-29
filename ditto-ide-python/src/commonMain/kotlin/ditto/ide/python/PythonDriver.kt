package ditto.ide.python

/**
 * What the machine's Python is given to run a document's blocks with ([PythonRunner]). It says what it does a line of JSON
 * at a time, on the output it was started with, and hears on its input: the program first, then that it is to stop, which
 * the input's end says too, so it never outlives who started it.
 *
 * All that a block writes, also what a program it starts writes, goes to one unnamed file, in the order written, read once
 * the block is done. A block's last statement is its value where that is an expression (none with a `;` after it, as in
 * Jupyter). Data frames, lists of one kind of data class, named tuple or dictionary, and dictionaries are tables; what knows
 * itself as Markdown or a picture (IPython's `_repr_markdown_`, `_repr_png_`, `_repr_jpeg_`) is that; and the figures of
 * Matplotlib a block leaves open are its pictures.
 */
internal const val PYTHON_DRIVER: String = """
import sys

def drive():
    import os, json, threading, time

    said = os.fdopen(os.dup(1), 'w')
    saying = threading.Lock()

    def say(**what):
        with saying:
            said.write(json.dumps(what) + '\n')
            said.flush()

    if sys.version_info < (3, 8):
        say(old=sys.version.split()[0])
        return
    say(python=sys.version.split()[0])

    import ast, base64, io, tempfile, traceback, types, warnings, atexit

    program = json.loads(heard.readline())
    nothing = os.open(os.devnull, os.O_RDONLY)
    os.dup2(nothing, 0)
    written = tempfile.TemporaryFile()
    for stream in (1, 2):
        os.dup2(written.fileno(), stream)
    sys.stdin = open(0, closefd=False)
    sys.stdout = open(1, 'w', encoding='utf-8', errors='backslashreplace', newline='\n', buffering=1, closefd=False)
    sys.stderr = open(2, 'w', encoding='utf-8', errors='backslashreplace', newline='\n', buffering=1, closefd=False)

    def output():
        for stream in (sys.stdout, sys.stderr):
            try:
                stream.flush()
            except Exception:
                pass
        written.seek(0)
        text = written.read().decode('utf-8', 'replace').replace('\r\n', '\n')
        written.seek(0)
        written.truncate()
        return text

    now = {'block': 0, 'name': '', 'done': False, 'printed': ''}
    main = threading.get_ident()
    ending = threading.Lock()

    def end(why):
        with ending:
            if now['done']:
                os._exit(0)
            line = None
            frame = sys._current_frames().get(main)
            while frame is not None:
                if frame.f_code.co_filename == now['name']:
                    line = frame.f_lineno
                    break
                frame = frame.f_back
            say(block=now['block'], output=now['printed'] + output(), error={'message': why, 'line': line})
            os._exit(0)

    def hear():
        heard.readline()
        end('Stopped')

    def measure():
        while True:
            time.sleep(0.1)
            if os.fstat(written.fileno()).st_size > program['most']:
                end('Stopped: it printed more than %d MB' % (program['most'] >> 20))

    for watch in (hear, measure):
        threading.Thread(target=watch, daemon=True).start()

    class Markdown:
        def __init__(self, text):
            self.text = str(text)

        def __repr__(self):
            return self.text

        def _repr_markdown_(self):
            return self.text

    def markdown(text):
        return Markdown(text)

    def root(value):
        return (getattr(type(value), '__module__', None) or '').split('.')[0]

    def missing(value):
        if value is None:
            return True
        try:
            return bool(value != value)
        except Exception:
            return root(value) == 'pandas'

    def cell(value):
        if isinstance(value, (str, bytes, list, dict, tuple, set)):
            return str(value)
        if missing(value):
            return ''
        if isinstance(value, float):
            size = abs(float(value))
            return '%.6g' % value if 0 < size < 1e-4 or size >= 1e15 else str(round(float(value), 6))
        return str(value)

    def table(columns, rows, more=0):
        return {'columns': [str(column) for column in columns], 'rows': [[cell(value) for value in row] for row in rows], 'more': more}

    ROWS = 1000

    def frame(value):
        if root(value) == 'pandas' and type(value).__name__ == 'Series':
            value = value.to_frame()
        if type(value).__name__ != 'DataFrame':
            return None
        if root(value) == 'pandas':
            part = value.head(ROWS)
            plain = type(value.index).__name__ == 'RangeIndex' and value.index.name is None
            columns = [' / '.join(map(str, column)) if isinstance(column, tuple) else column for column in value.columns]
            rows = [list(row) for row in part.itertuples(index=False, name=None)]
            if not plain:
                names = [name if name is not None else '' for name in value.index.names]
                columns = names + columns
                rows = [(list(at) if len(names) > 1 else [at]) + row for at, row in zip(part.index, rows)]
            return table(columns, rows, len(value) - len(part))
        if root(value) == 'polars':
            part = value.head(ROWS)
            return table(value.columns, part.rows(), value.height - part.height)
        return None

    def fields(value):
        import dataclasses
        if dataclasses.is_dataclass(value):
            return [(field.name, getattr(value, field.name)) for field in dataclasses.fields(value) if field.repr]
        if isinstance(value, tuple) and hasattr(value, '_fields'):
            return list(zip(value._fields, value))
        if type(value) is dict and all(isinstance(key, str) for key in value):
            return list(value.items())
        return None

    def listed(value):
        if type(value) is dict and value:
            items = list(value.items())
            return table(['Key', 'Value'], items[:ROWS], max(0, len(items) - ROWS))
        if type(value) not in (list, tuple) or not value or any(type(one) is not type(value[0]) for one in value):
            return None
        first = fields(value[0])
        if not first:
            return None
        names = [name for name, _ in first]
        rows = []
        for one in value[:ROWS]:
            row = dict(fields(one) or [])
            if set(row) != set(names):
                return None
            rows.append([row[name] for name in names])
        return table(names, rows, max(0, len(value) - ROWS))

    def itself(value, how):
        make = None if isinstance(value, type) else getattr(type(value), how, None)
        return make(value) if callable(make) else None

    def picture(data, kind):
        return {'type': kind, 'data': data if isinstance(data, str) else base64.b64encode(data).decode('ascii')}

    def drawn(figure):
        out = io.BytesIO()
        with warnings.catch_warnings():
            warnings.simplefilter('ignore')
            figure.savefig(out, format='png', bbox_inches='tight')
        return picture(out.getvalue(), 'image/png')

    def figures():
        plot = sys.modules.get('matplotlib.pyplot')
        if plot is None:
            return []
        try:
            return [drawn(plot.figure(number)) for number in plot.get_fignums()]
        finally:
            plot.close('all')

    def plots(value):
        # What a call that draws gives back: Matplotlib's lines and axes, alone or in a list or an array.
        if root(value) == 'matplotlib':
            return True
        if isinstance(value, (list, tuple)) or type(value).__name__ == 'ndarray' and getattr(value, 'dtype', None) == object:
            return any(plots(one) for one in list(value)[:20])
        return False

    def shown(value):
        # How the last value of a block shows, and the block's pictures.
        pictures = figures()
        if value is None or pictures and plots(value):
            return None, pictures
        if root(value) == 'matplotlib' and type(value).__name__ == 'Figure':
            return None, [drawn(value)]
        text = itself(value, '_repr_markdown_')
        if text is not None:
            return {'markdown': str(text)}, pictures
        for how, kind in (('_repr_png_', 'image/png'), ('_repr_jpeg_', 'image/jpeg')):
            data = itself(value, how)
            if data:
                return None, pictures + [picture(data[0] if isinstance(data, tuple) else data, kind)]
        rows = frame(value) or listed(value)
        if rows is not None:
            return {'table': rows}, pictures
        if isinstance(value, str) or root(value) == 'numpy' and type(value).__name__ != 'ndarray':
            return {'text': str(value)}, pictures
        return {'text': repr(value)}, pictures

    def run(code, name):
        tree = ast.parse(code, name)
        last = None
        if tree.body and isinstance(tree.body[-1], ast.Expr):
            at = tree.body[-1]
            after = code.split('\n')[at.end_lineno - 1].encode('utf-8')[at.end_col_offset:].strip()
            if after.startswith(b';'):
                exec(compile(tree, name, 'exec', dont_inherit=True), names)
                return None
            last = ast.Expression(tree.body.pop().value)
        exec(compile(tree, name, 'exec', dont_inherit=True), names)
        return None if last is None else eval(compile(last, name, 'eval', dont_inherit=True), names)

    def failure(problem, name):
        if isinstance(problem, SyntaxError) and problem.filename == name:
            return {'message': '%s: %s' % (type(problem).__name__, problem.msg), 'line': problem.lineno}
        if isinstance(problem, SystemExit):
            return {'message': 'It ended the program: exit(%s)' % ('' if problem.code is None else problem.code), 'line': None}
        line = None
        for frame, number in traceback.walk_tb(problem.__traceback__):
            if frame.f_code.co_filename == name:
                line = number
        return {'message': ''.join(traceback.format_exception_only(type(problem), problem)).strip(), 'line': line}

    def variables():
        # What the blocks hold, but for what they import, define or keep to themselves.
        import reprlib
        short = reprlib.Repr()
        short.maxlist = short.maxtuple = short.maxdict = short.maxset = short.maxfrozenset = short.maxdeque = short.maxarray = 20
        short.maxstring = short.maxother = short.maxlong = 200
        kinds = (type, types.ModuleType, types.FunctionType, types.BuiltinFunctionType)
        found = []
        for name, value in list(names.items()):
            if name.startswith('_') or isinstance(value, kinds):
                continue
            try:
                if type(value).__name__ == 'DataFrame':
                    text = '%d rows, %d columns' % tuple(value.shape)
                elif root(value) in ('pandas', 'polars') and type(value).__name__ == 'Series':
                    text = short.repr(value.head(21).to_list())
                else:
                    text = short.repr(value)
            except Exception:
                continue
            text = ' '.join(text.split('\n')) if len(text) <= 200 else ' '.join(text[:200].split('\n')) + '\u2026'
            found.append({'name': name, 'type': type(value).__name__, 'value': text})
        return found

    # The blocks' own main module, as a script's is.
    module = types.ModuleType('__main__')
    module.__dict__.update(__builtins__=__builtins__, markdown=markdown)
    sys.modules['__main__'] = module
    names = module.__dict__
    sys.argv = ['']
    warnings.filterwarnings('ignore', message='.*is non-interactive.*')

    for index, code in enumerate(program['blocks']):
        name = '<block %d>' % (index + 1)
        now.update(block=index, name=name)
        value, pictures, error = None, [], None
        try:
            value, pictures = shown(run(code, name))
        except BaseException as problem:
            error = failure(problem, name)
            try:
                pictures = figures()
            except BaseException:
                pictures = []
        last = error is not None or index == len(program['blocks']) - 1
        now['printed'] = output()
        held = variables() if last else []
        with ending:
            say(block=index, output=now['printed'], value=value, pictures=pictures, error=error, variables=held)
            now.update(printed='', done=last)
        if error is not None:
            break
    try:
        atexit._run_exitfuncs()
    finally:
        os._exit(0)

drive()
"""
