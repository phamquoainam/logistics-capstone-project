"""Pure observer plumbing checks; JSON fixtures are never business E2E evidence."""
import ast
import json
from pathlib import Path
import tempfile
import unittest


class ObserverCheckpointTests(unittest.TestCase):
    def test_same_trace_quote_binding_and_no_foreign_ack(self):
        module = ast.parse(Path(__file__).with_name('observe-owned-browser-db.py').read_text(encoding='utf-8'))
        function = next(x for x in module.body if isinstance(x, ast.FunctionDef) and x.name == 'acknowledge_browser_checkpoints')
        code = compile(ast.Module(body=[function], type_ignores=[]), '<observer-checkpoint>', 'exec')
        with tempfile.TemporaryDirectory(prefix='s1-observer-unit-') as temporary:
            directory = Path(temporary)
            browser = directory / 'admin-core-browser-unit'
            browser.mkdir()
            quote = '01234567-89ab-4cde-8fab-0123456789ab'
            trace = browser / 's1-real-business-ui.json'
            trace.write_text(json.dumps({'audience': 'BUSINESS', 'checkpoints': [{'sequence': 1, 'phase': 'QUOTE_READY', 'data': {'quoteId': quote}}]}), encoding='utf-8')
            snapshot = {'quotes': [{'quoteId': quote, 'consumedBy': None}], 'shipments': []}
            scope = {'directory': directory, 'json': json, 'a': type('Args', (), {'execution': 'unit-only'})(),
                     'current': {'owned_unit': snapshot}, 'snapshots': {'owned_unit': {}},
                     'timings': {'checkpointFilesSeen': 0}, 'save': lambda: None}
            exec(code, scope)
            scope['acknowledge_browser_checkpoints']()
            result = json.loads((browser / 's1-real-business-db-observed.json').read_text(encoding='utf-8'))
            self.assertEqual(1, len(result['checkpoints']))
            self.assertEqual('owned_unit', result['checkpoints'][0]['database'])
            scope['acknowledge_browser_checkpoints']()
            self.assertEqual(1, len(json.loads((browser / 's1-real-business-db-observed.json').read_text(encoding='utf-8'))['checkpoints']))


if __name__ == '__main__':
    unittest.main()
