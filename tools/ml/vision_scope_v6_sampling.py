"""Torch-free sampling probabilities; class prior stays unchanged from shuffle."""
from collections import Counter, defaultdict
import math
from numbers import Real


BUCKETS = {
    'IN_SCOPE': {
        'CATTLE_CONTEXT': 'cattle-context',
        'CATTLE_SKIN_CLOSEUP': 'cattle-anatomy',
        'CATTLE_UDDER_CLOSEUP': 'cattle-anatomy',
        'CATTLE_UDDER_CONTEXT': 'cattle-anatomy',
        'CATTLE_UDDER_REGION': 'cattle-anatomy'},
    'OUT_OF_SCOPE': {
        'OTHER_ANIMAL_UDDER_CONTEXT': 'other-animal-anatomy',
        'WILD_BOVINE_CONTEXT': 'wild-bovine',
        'OTHER_ANIMAL': 'other-animal',
        'OTHER_ANIMAL_CONTEXT': 'other-animal',
        'SCENERY_OR_OBJECT': 'non-animal',
        'TEXT_OR_CHART': 'non-animal',
        'ILLUSTRATION_OR_GRAPHIC': 'non-animal',
        'ILLUSTRATION_OR_TOY': 'non-animal'}}


def training_probabilities(rows, mix=.25):
    """(1-mix)/N + mix * class_prior/(buckets*sources*images_in_source).

    Sources are declared source_group values, not independently verified farms.
    Weighted CE may therefore retain its empirical class weights unchanged.
    """
    if (not rows or isinstance(mix, bool) or not isinstance(mix, Real)
            or not math.isfinite(mix) or not 0 <= mix <= 1):
        raise ValueError('Nonempty training rows and finite mixture in [0,1] required')
    groups = defaultdict(lambda: defaultdict(Counter))
    classes, ids = Counter(), set()
    keys = []
    for row in rows:
        label, subtype, source = (row.get(k) for k in ('scope_label', 'subtype', 'source_group'))
        image_id = row.get('image_id')
        if (row.get('split') != 'train' or label not in BUCKETS or subtype not in BUCKETS[label]
                or not isinstance(source, str) or not source.strip() or source != source.strip()
                or not isinstance(image_id, str) or not image_id.strip() or image_id in ids):
            raise ValueError('Sampling requires unique, reviewed train-only IDs/source/mapped subtype')
        ids.add(image_id)
        bucket = BUCKETS[label][subtype]
        groups[label][bucket][source] += 1
        classes[label] += 1
        keys.append((label, bucket, source))
    if set(classes) != set(BUCKETS):
        raise ValueError('Both scope classes required for this controlled comparison')
    n = len(rows)
    return [(1-mix)/n + mix*(classes[label]/n)/len(groups[label])/len(groups[label][bucket])
            /groups[label][bucket][source] for label, bucket, source in keys]
