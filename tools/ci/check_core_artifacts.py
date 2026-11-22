"""Reject test-only code in the Core artifacts copied into the runtime image."""

from pathlib import Path
import re
import sys
from zipfile import BadZipFile, ZipFile


TEST_ONLY_CLASS = re.compile(
    r'(^|/)com/smartcattle/core_service/(?:testsupport/.*|integration/ai/gateway/CoArena[^/]*)\.class$'
)


if __name__ == '__main__':
    if len(sys.argv) < 2:
        sys.exit('Pass the Core JAR path(s) to verify')
    for argument in sys.argv[1:]:
        path = Path(argument)
        try:
            with ZipFile(path) as jar:
                entries = jar.namelist()
        except (OSError, BadZipFile) as error:
            sys.exit(f'Cannot read Core artifact {path.name}: {error}')
        if not entries:
            sys.exit(f'Empty Core artifact: {path.name}')
        leaked = sorted(name for name in entries if TEST_ONLY_CLASS.search(name))
        if leaked:
            sys.exit(f'Test-only classes in {path.name}: {", ".join(leaked)}')
        print(f'Checked {path.name}: no test-only evaluation classes')
