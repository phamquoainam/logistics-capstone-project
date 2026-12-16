"""Exercise the checked-out Orders and Pricing code on synthetic inputs in memory."""
from collections import Counter
import os
from pathlib import Path
import sys
import subprocess
import xml.etree.ElementTree as ET

# Isolated Python omits the script directory. Trust this checkout, never the working directory.
if __name__ == '__main__' and str(Path(__file__).resolve().parent) not in sys.path:
    sys.path.insert(0, str(Path(__file__).resolve().parent))

from plan import ROOT, catalog, encode, require, select, verify


def main():
    _, orders, _ = catalog()
    target = ROOT / 'app/backend/target'
    report, = (target / 'surefire-reports').glob('TEST-*.RoadTariffCalculationTests.xml')
    suite = ET.parse(report).getroot()
    require(int(suite.get('tests')) > 0 and all(suite.get(k) == '0' for k in
            ('failures', 'errors', 'skipped')), 'run RoadTariffCalculationTests first')
    cp = suite.find(".//property[@name='java.class.path']").get('value').split(os.pathsep)
    libraries = [Path(p) for p in cp if Path(p).name.startswith(
        ('jackson-annotations-', 'jackson-core-', 'jackson-databind-'))]
    require(len(libraries) == 3 and all(p.is_file() and p.suffix == '.jar' for p in libraries),
            'missing test dependencies')
    classes = target / 'classes'
    require(str(classes) in cp, 'foreign worktree')
    for name in ('orders/internal/application/BusinessCsv', 'orders/internal/domain/ShippingPreparation',
                 'pricing/internal/domain/RoadTariffCalculation', 'pricing/internal/domain/QuoteSnapshotPolicy'):
        path = 'com/elogistic/backend/' + name
        require((classes / (path + '.class')).stat().st_mtime_ns >=
                (target.parent / 'src/main/java' / (path + '.java')).stat().st_mtime_ns, 'recompile ' + name)
    rows = [{k: item[k] for k in ('reference', 'inputPath', 'parcels')}
            for item, _ in select(orders, 'showcase', extended=True)]
    command = ['java', '-cp', os.pathsep.join(map(str, [classes, *libraries])),
               str(Path(__file__).with_name('CheckInputs.java'))]
    lines = subprocess.run(command, input=encode(rows), stdout=subprocess.PIPE, check=True).stdout.decode().splitlines()
    require(lines.pop() == 'MER-04 6', 'import count')
    results = {}
    for line in lines:
        ref, zone, amount = line.split()
        require((ref, zone) not in results and (amount == 'OUTSIDE_D1' or int(amount) > 0), ref)
        results[ref, zone] = amount
    require(set(results) == {(r['reference'], z) for r in rows for z in ('INTRA', 'INTER')}, 'missing result')
    sample = verify.read('batches')['batches']['compare']
    require(all(results[r, 'INTRA'] == '28000' and results[r, 'INTER'] == '43000' for r in sample),
            'D3 one kilogram control')
    print('Orders', len(rows), 'MER-04 6 valid + duplicate denial. V20 controls only, no live quotes.')
    print(Counter((zone, 'rejected' if value == 'OUTSIDE_D1' else 'snapshot checked')
                  for (_, zone), value in results.items()))


if __name__ == '__main__':
    main()
