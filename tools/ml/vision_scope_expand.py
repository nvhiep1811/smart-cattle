"""Opt-in public expansion; all images remain unapproved, separate from v1."""
import argparse
from collections import Counter
from concurrent.futures import ThreadPoolExecutor
import hashlib
from html.parser import HTMLParser
import io
import json
from pathlib import Path, PurePosixPath
import re
import stat
import tempfile
import threading
import time
from urllib.parse import urlencode, urlsplit
from urllib.request import HTTPRedirectHandler, Request, build_opener
import zipfile

from PIL import Image

from cattle_pipeline import contact_sheets, file_digest, group_images, read_csv, write_csv, write_json
from vision_scope_collect import audit_photo, attach_overlap, contained_path, save_collection_rows, store_stream

HOSTS = {'zenodo.org', 'commons.wikimedia.org', 'upload.wikimedia.org', 'thumb.wikimedia.org'}
CATEGORIES = (
    'Lumpy Skin Disease', 'Veterinary dermatology', 'Tick infestation in cattle',
    'Diseases and disorders of cattle', 'Cattle anatomy', 'Zebu cattle', 'Cattle in Vietnam',
    'Cattle coats', 'Cow skin', 'Dermatophytosis in animals', 'Mange in animals',
    'Dogs with excess skin', 'Hairless dogs', 'Shar-Pei', 'Domestic pigs',
    'Human skin', 'Atopic dermatitis', 'Psoriasis', 'Drawings of cattle',
    'Paintings of cattle', 'Sculptures of cattle', 'Cow toys')
FMD_RECORD = 'https://zenodo.org/api/records/7779246'


def public_url(url):
    parsed = urlsplit(url)
    if (parsed.scheme != 'https' or parsed.hostname not in HOSTS or parsed.username
            or parsed.password or parsed.port not in (None, 443)):
        raise ValueError('Outside the public expansion allowlist')


class Redirect(HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        public_url(newurl)
        return super().redirect_request(req, fp, code, msg, headers, newurl)


def preview_url(url, original_url):
    public_url(url)
    original = urlsplit(original_url)
    expected = '/wikipedia/commons/thumb/' + original.path.removeprefix('/wikipedia/commons/') + '/'
    if (original.hostname != 'upload.wikimedia.org' or
            urlsplit(url).hostname not in {'upload.wikimedia.org','thumb.wikimedia.org'} or
            not urlsplit(url).path.startswith(expected)):
        raise ValueError('Thumbnail is not the API rendition of the original photo')


class PreviewRedirect(Redirect):
    def __init__(self, original_url):
        super().__init__()
        self.original_url = original_url

    def redirect_request(self, req, fp, code, msg, headers, newurl):
        preview_url(newurl,self.original_url)
        return super().redirect_request(req,fp,code,msg,headers,newurl)


class TimedStream:
    def __init__(self, response, deadline):
        self.response, self.deadline = response, deadline

    def read(self, amount):
        if time.monotonic() >= self.deadline:
            raise ValueError('Public download reached its cooperative time budget')
        return self.response.read1(min(amount, 65536))


def download(url, destination, max_bytes, *, seconds=180, original_identity=None):
    public_url(url)
    if original_identity: preview_url(url,original_identity)
    deadline = time.monotonic() + seconds
    redirect = PreviewRedirect(original_identity) if original_identity else Redirect()
    with build_opener(redirect).open(Request(url, headers={
            'User-Agent': 'SmartCattle-public-dataset-review/1.0'}), timeout=25) as response:
        declared = response.headers.get('Content-Length')
        if declared and int(declared) > max_bytes:
            raise ValueError('Declared public object exceeds its byte budget')
        return store_stream(TimedStream(response, deadline), destination, max_bytes=max_bytes)


def metadata(url, path):
    download(url, path, 3_000_000)
    return json.loads(Path(path).read_text(encoding='utf-8'))


def publisher_digest(path, algorithm):
    digest = hashlib.new(algorithm)
    with Path(path).open('rb') as stream:
        for block in iter(lambda: stream.read(1024 * 1024), b''):
            digest.update(block)
    return digest.hexdigest()


class PlainText(HTMLParser):
    def __init__(self):
        super().__init__()
        self.parts = []

    def handle_data(self, data):
        self.parts.append(data)


def plain(value):
    parser = PlainText()
    parser.feed(value)
    return ' '.join(' '.join(parser.parts).split())


def commons_candidate(page, category):
    info = page.get('imageinfo', [{}])[0]
    ext = info.get('extmetadata', {})
    field = lambda name: ext.get(name, {}).get('value', '')
    name, license_url = field('LicenseShortName'), field('LicenseUrl')
    license_url = license_url.replace('http://', 'https://').rstrip('/') + '/'
    match = re.fullmatch(r'CC BY(-SA)? ([234]\.0)', name)
    if match:
        expected = 'https://creativecommons.org/licenses/by' + ('-sa' if match[1] else '') + '/' + match[2] + '/'
        if license_url != expected:
            raise ValueError('License name and URL do not agree')
        rights = 'PENDING_SHAREALIKE' if match[1] else 'PENDING_ATTRIBUTION'
    elif name == 'CC0' and license_url == 'https://creativecommons.org/publicdomain/zero/1.0/':
        rights = 'PENDING_CC0_PROVENANCE'
    elif name == 'Public domain' and field('Copyrighted') == 'False':
        license_url = 'https://creativecommons.org/publicdomain/mark/1.0/'
        rights = 'PENDING_PUBLIC_DOMAIN_JURISDICTION'
    else:
        raise ValueError('No supported commercial-compatible rights declaration')
    author, credit = plain(field('Artist')), plain(field('Credit'))
    if not author or not credit:
        raise ValueError('Missing author or source-credit evidence')
    url, landing = info.get('url', ''), info.get('descriptionurl', '')
    public_url(url)
    public_url(landing)
    if urlsplit(url).hostname != 'upload.wikimedia.org' or urlsplit(landing).hostname != 'commons.wikimedia.org':
        raise ValueError('Commons media identity uses a different host')
    if (info.get('mime') not in {'image/jpeg', 'image/png'} or
            not 0 < info.get('size', 0) <= 15_000_000 or
            not 0 < info.get('width', 0) * info.get('height', 0) <= 20_000_000):
        raise ValueError('Unsupported, oversized or missing media dimensions')
    if not isinstance(page.get('pageid'), int) or not re.fullmatch('[0-9a-f]{40}', info.get('sha1', '')):
        raise ValueError('Missing public image identity/checksum')
    return dict(image_id='commons-' + str(page['pageid']), original_url=url, source=landing,
        source_label=category, source_category=category, source_credit=credit,
        author=author, source_group='commons-author-' + hashlib.sha256(author.casefold().encode()).hexdigest()[:20],
        license=license_url, license_status='COMMONS_FILE_DECLARATION', rights_review_status=rights,
        privacy_review_status='PENDING', source_description=plain(field('ImageDescription')),
        expected_sha1=info['sha1'], declared_bytes=info['size'], mime=info['mime'])


def preview_candidate(page, category):
    info = page.get('imageinfo', [{}])[0]
    url = info.get('thumburl', '')
    preview_url(url,info.get('url',''))
    rendered = dict(info, mime=info.get('thumbmime'), width=info.get('thumbwidth', 0),
                    height=info.get('thumbheight', 0), size=2_000_000)
    row = commons_candidate(dict(page, imageinfo=[rendered]), category)
    return dict(row, download_url=url, publisher_original_sha1=info.get('sha1'),
        publisher_original_sha1_verification='NOT_VERIFIED_THUMBNAIL',
        media_variant='PUBLISHER_THUMBNAIL', rendered_width=rendered['width'],
        rendered_height=rendered['height'], declared_bytes=info.get('size'),
        thumbnail_byte_budget=2_000_000, derivative_note='Publisher-scaled rendition; original not downloaded')


def image_members(archive, *, max_bytes=600_000_000):
    selected = []
    for item in archive.infolist():
        path = PurePosixPath(item.filename)
        if (path.is_absolute() or '..' in path.parts or ':' in item.filename or '\\' in item.filename
                or stat.S_ISLNK(item.external_attr >> 16)):
            raise ValueError('Unsafe archive entry')
        if item.is_dir() or '__MACOSX' in path.parts or path.name.startswith('._'):
            continue
        if path.suffix.lower() in {'.jpg', '.jpeg', '.png'}:
            if item.file_size > 15_000_000:
                raise ValueError('Oversized archive image')
            selected.append(item)
    if not selected or len(selected) > 4000 or sum(item.file_size for item in selected) > max_bytes:
        raise ValueError('Archive exceeds image count/byte budget or is empty')
    return selected


class ByteBudget:
    def __init__(self, limit):
        self.limit, self.reserved, self.lock = limit, 0, threading.Lock()

    def reserve(self, size):
        if size < 0:
            raise ValueError('Negative byte reservation')
        with self.lock:
            if self.reserved + size > self.limit:
                return False
            self.reserved += size
            return True


def collect(output, categories=CATEGORIES, *, include_fmd=True, resume=False):
    output = Path(output)
    if resume:
        for name in ('source-images.csv', 'collection-receipt.json',
                     'collection-failures.csv', 'review-inventory.csv', 'audit-receipt.json',
                     'contact-sheets', 'known-manifest-v2.csv', 'known-baseline-receipt.json',
                     'known-baseline-failures.csv', 'decode-failures.csv'):
            if (output / name).exists():
                raise FileExistsError(output / name)
        if output.is_symlink() or output.is_junction():
            raise ValueError('Resume root is a filesystem link')
        output.resolve(strict=True)
        for path in output.rglob('*'):
            contained_path(output, path)
    else:
        output.mkdir(parents=True, exist_ok=False)
    sources = contained_path(output, output / 'sources')
    sources.mkdir(exist_ok=resume)
    images = contained_path(output, output / 'images')
    config = dict(categories=list(categories), include_fmd=include_fmd, media_variant='ORIGINAL')
    config_path = output / 'collection-config.json'
    if resume:
        if not config_path.exists() or json.loads(config_path.read_text(encoding='utf-8')) != config:
            raise ValueError('Resume configuration differs from original collection')
    else:
        write_json(config_path, config)
    checkpoint = output / 'commons-images.csv'
    records, failures, candidates = [], [], {}
    if resume and checkpoint.exists():
        records = read_csv(checkpoint)
        for row in records:
            path = contained_path(output, images / row['relative_path'])
            if publisher_digest(path, 'sha1') != row['expected_sha1']:
                raise ValueError('Commons checkpoint image checksum differs')
    for index, category in enumerate(() if checkpoint.exists() else categories):
        continuation = {}
        for page_index in range(2):
            query = dict(action='query', format='json', generator='categorymembers',
                gcmtitle='Category:' + category, gcmtype='file', gcmlimit=100,
                prop='imageinfo', iiprop='url|extmetadata|size|sha1|mime', **continuation)
            path = sources / f'commons-category-{index:02d}-{page_index}.json'
            try:
                if resume:
                    if not path.exists():
                        failures.append(dict(image_id='metadata', source_label=category,
                            stage='UNFETCHED_PREVIOUS_ATTEMPT', error='Not retrying missing/failed cached category'))
                        break
                    payload = json.loads(path.read_text(encoding='utf-8'))
                else:
                    payload = metadata('https://commons.wikimedia.org/w/api.php?' + urlencode(query), path)
                    time.sleep(1)
                if 'error' in payload:
                    raise ValueError('Commons API returned an error object')
                for page in payload.get('query', {}).get('pages', {}).values():
                    try:
                        row = commons_candidate(page, category)
                        row['source_metadata_sha256'] = file_digest(path)
                        if row['image_id'] in candidates:
                            old = candidates[row['image_id']]
                            old['source_category'] += ';' + category
                        else:
                            candidates[row['image_id']] = row
                    except (ValueError, IndexError, TypeError) as error:
                        failures.append(dict(image_id=str(page.get('pageid', '')), source_label=category,
                                             stage='MEDIA_OR_RIGHTS_REJECTION', error=str(error)))
                continuation = payload.get('continue', {})
                print(f'Commons {category}: {len(payload.get("query", {}).get("pages", {}))} metadata rows', flush=True)
                if not continuation:
                    break
            except (OSError, ValueError) as error:
                failures.append(dict(image_id='metadata', source_label=category, stage='SOURCE_FAILURE', error=str(error)))
                print(f'Commons metadata unavailable {category}: {error}', flush=True)
                break
    counts, authors, selected = Counter(), Counter(), []
    budget = ByteBudget(900_000_000)
    # Deterministic metadata-only selection; bounded API pages are not random sampling.
    for row in sorted(candidates.values(), key=lambda r: hashlib.sha256(r['image_id'].encode()).hexdigest()):
        if counts[row['source_label']] >= 80 or authors[row['source_group']] >= 20:
            continue
        if not budget.reserve(row['declared_bytes']):
            failures.append(dict(image_id=row['image_id'], source_label=row['source_label'],
                                 stage='BYTE_BUDGET', error='Batch reservation budget reached'))
            continue
        selected.append(row)
        counts[row['source_label']] += 1
        authors[row['source_group']] += 1

    throttled = threading.Event()

    def one(row):
        if throttled.is_set():
            return dict(image_id=row['image_id'], source_label=row['source_label'],
                        stage='SOURCE_RATE_LIMIT', error='Queued download skipped after source returned 429')
        try:
            suffix = '.png' if row['mime'] == 'image/png' else '.jpg'
            path = contained_path(output, images / 'commons' / (row['image_id'] + suffix))
            if not path.exists():
                download(row['original_url'], path, row['declared_bytes'])
            if publisher_digest(path, 'sha1') != row['expected_sha1']:
                raise ValueError('Image differs from publisher SHA1')
            print('Commons downloaded ' + row['image_id'], flush=True)
            return dict(row, relative_path=path.relative_to(images).as_posix())
        except (OSError, ValueError) as error:
            if getattr(error, 'code', None) == 429:
                throttled.set()
            return dict(image_id=row['image_id'], source_label=row['source_label'],
                        stage='DOWNLOAD_FAILURE', error=str(error))

    with ThreadPoolExecutor(max_workers=4) as executor:
        for row in executor.map(one, selected):
            (failures if 'error' in row else records).append(row)
    if not checkpoint.exists():
        save_collection_rows(checkpoint, records)
    if include_fmd:
        try:
            record_path = sources / 'fmd-record.json'
            record = (json.loads(record_path.read_text(encoding='utf-8')) if record_path.exists()
                      else metadata(FMD_RECORD, record_path))
            if record.get('metadata', {}).get('license', {}).get('id') != 'cc-by-4.0':
                raise ValueError('FMD publisher rights not verified CC BY 4.0')
            file = next(item for item in record['files'] if item['key'] == 'FMD_Cattle.zip')
            if file['size'] > 200_000_000:
                raise ValueError('FMD archive exceeds declared budget')
            archive_path = sources / 'FMD_Cattle.zip'
            if not archive_path.exists():
                download('https://zenodo.org/records/7779246/files/FMD_Cattle.zip?download=1', archive_path,
                         file['size'], seconds=300)
            if file['checksum'] != 'md5:' + publisher_digest(archive_path, 'md5'):
                raise ValueError('FMD publisher archive checksum differs')
            with zipfile.ZipFile(archive_path) as archive:
                members = image_members(archive)
                for item in members:
                    image_id = 'fmd777-' + hashlib.sha256(item.filename.encode()).hexdigest()[:20]
                    path = images / 'fmd' / (image_id + PurePosixPath(item.filename).suffix.lower())
                    try:
                        with archive.open(item) as stream:
                            store_stream(stream, path, max_bytes=15_000_000)
                        records.append(dict(image_id=image_id, relative_path=path.relative_to(images).as_posix(),
                            source='https://zenodo.org/records/7779246', source_label='FMD_Cattle_source_only',
                            source_group='fmd777-unknown-animal-source', author='Osborn, Abbie',
                            license='https://creativecommons.org/licenses/by/4.0/',
                            rights_review_status='PENDING_SOURCE_PROVENANCE',
                            archive_member=item.filename, source_metadata_sha256=file_digest(record_path)))
                    except (OSError, ValueError, zipfile.BadZipFile) as error:
                        failures.append(dict(image_id=image_id, stage='ARCHIVE_MEMBER', error=str(error)))
                print(f'FMD archive: {len(members)} image entries, publisher MD5 verified', flush=True)
        except (OSError, ValueError, StopIteration, zipfile.BadZipFile) as error:
            failures.append(dict(image_id='fmd-source', stage='SOURCE_FAILURE', error=str(error)))
    save_collection_rows(output / 'source-images.csv', records)
    if failures:
        write_csv(output / 'collection-failures.csv', failures)
    write_json(output / 'collection-receipt.json', dict(status='COLLECTED_REVIEW_ONLY',
        images=len(records), source_labels=dict(Counter(row['source_label'] for row in records)),
        failure_stages=dict(Counter(row['stage'] for row in failures)),
        commons_selected=len(selected), commons_reserved_bytes=budget.reserved,
        labels_approved=0, training_performed=False))


def collect_previews(output, categories=CATEGORIES, *, metadata_cache=None):
    """One paced attempt per public rendition, no original fallback or resume."""
    output = Path(output)
    if metadata_cache:
        metadata_cache = Path(metadata_cache)
        cached_config = json.loads((metadata_cache.parent/'collection-config.json').read_text(encoding='utf-8'))
        if (cached_config.get('categories') != list(categories) or
                cached_config.get('media_variant') != 'PUBLISHER_THUMBNAIL'):
            raise ValueError('Cached metadata categories differ from requested collection')
    output.mkdir(parents=True, exist_ok=False)
    sources = output / 'sources'
    sources.mkdir()
    images = output / 'images'
    write_json(output / 'collection-config.json', dict(categories=list(categories),
        media_variant='PUBLISHER_THUMBNAIL', requested_width=1280,
        pages_per_category=1, files_per_page=50, download_delay_seconds=2,
        metadata_cache=str(metadata_cache) if metadata_cache else None))
    candidates, failures, records = {}, [], []
    throttled = False
    for index, category in enumerate(categories):
        if throttled:
            failures.append(dict(image_id='metadata',source_label=category,
                stage='SOURCE_RATE_LIMIT',error='Metadata skipped after provider 429'))
            continue
        query = dict(action='query',format='json',generator='categorymembers',
            gcmtitle='Category:'+category,gcmtype='file',gcmlimit=50,
            prop='imageinfo',iiprop='url|extmetadata|size|sha1|mime|thumbmime',iiurlwidth=1280)
        path = sources / f'commons-preview-category-{index:02d}.json'
        try:
            if metadata_cache:
                cached_path = metadata_cache/path.name
                if not cached_path.is_file():
                    failures.append(dict(image_id='metadata',source_label=category,
                        stage='UNFETCHED_PREVIOUS_ATTEMPT',error='Missing cached metadata; no network retry'))
                    continue
                payload = json.loads(cached_path.read_text(encoding='utf-8'))
                write_json(path,payload)
            else:
                payload = metadata('https://commons.wikimedia.org/w/api.php?'+urlencode(query),path)
            if 'error' in payload: raise ValueError('Commons API returned error object')
            for page in payload.get('query',{}).get('pages',{}).values():
                try:
                    row = preview_candidate(page,category)
                    row['source_metadata_sha256'] = file_digest(path)
                    if row['image_id'] in candidates:
                        candidates[row['image_id']]['source_category'] += ';'+category
                    else:
                        candidates[row['image_id']] = row
                except (ValueError,IndexError,TypeError) as error:
                    failures.append(dict(image_id=str(page.get('pageid','')),source_label=category,
                        stage='MEDIA_OR_RIGHTS_REJECTION',error=str(error)))
            print(f'Preview metadata {category}: {len(payload.get("query",{}).get("pages",{}))} files',flush=True)
        except (OSError,ValueError) as error:
            throttled = getattr(error,'code',None) == 429
            failures.append(dict(image_id='metadata',source_label=category,stage='SOURCE_FAILURE',error=str(error)))
        if not metadata_cache: time.sleep(2)
    counts, authors = Counter(), Counter()
    for row in sorted(candidates.values(),key=lambda r:hashlib.sha256(r['image_id'].encode()).hexdigest()):
        if throttled:
            failures.append(dict(image_id=row['image_id'],source_label=row['source_label'],
                stage='SOURCE_RATE_LIMIT',error='Rendition skipped after provider 429'))
            continue
        if counts[row['source_label']] >= 40 or authors[row['source_group']] >= 20:
            failures.append(dict(image_id=row['image_id'],source_label=row['source_label'],
                stage='DIVERSITY_BUDGET',error='Category/author cap reached'))
            continue
        counts[row['source_label']] += 1
        authors[row['source_group']] += 1
        suffix = '.png' if row['mime']=='image/png' else '.jpg'
        path = contained_path(output,images/'commons'/(row['image_id']+suffix))
        try:
            download(row['download_url'],path,row['thumbnail_byte_budget'],original_identity=row['original_url'])
            # Publisher SHA1 identifies original, not this scaled rendition.
            records.append(dict(row,relative_path=path.relative_to(images).as_posix(),
                                download_sha256=file_digest(path)))
            print('Preview downloaded '+row['image_id'],flush=True)
        except (OSError,ValueError) as error:
            throttled = getattr(error,'code',None)==429
            failures.append(dict(image_id=row['image_id'],source_label=row['source_label'],
                stage='DOWNLOAD_FAILURE',error=str(error)))
        time.sleep(2)
    save_collection_rows(output/'source-images.csv',records)
    if failures: write_csv(output/'collection-failures.csv',failures)
    write_json(output/'collection-receipt.json',dict(status='COLLECTED_REVIEW_ONLY',
        images=len(records),source_labels=dict(Counter(r['source_label'] for r in records)),
        failure_stages=dict(Counter(r['stage'] for r in failures)),
        candidates=len(candidates),media_variant='PUBLISHER_THUMBNAIL',
        original_checksum_verified=False,labels_approved=0,training_performed=False))


def import_datahub(output):
    """Import only the publisher's unbalanced subset; never execute notebooks."""
    output = Path(output)
    if output.is_symlink() or output.is_junction(): raise ValueError('Import root is a filesystem link')
    for name in ('source-images.csv','collection-receipt.json','review-inventory.csv','images'):
        if (output/name).exists(): raise FileExistsError(output/name)
    record_path = contained_path(output,output/'sources'/'record.json')
    record = json.loads(record_path.read_text(encoding='utf-8'))
    if record.get('id') != 11003967:
        raise ValueError('DataHub publisher record identity differs')
    creators = record.get('metadata',{}).get('creators',[])
    authors = [plain(creator.get('name','')) for creator in creators]
    if not authors or not all(authors): raise ValueError('DataHub source attribution missing')
    if record.get('metadata',{}).get('license',{}).get('id') != 'cc-by-4.0':
        raise ValueError('DataHub license is not confirmed CC BY 4.0')
    descriptor = next(item for item in record['files'] if item['key']=='LumpySkinDisease_DataHub.zip')
    outer = contained_path(output,output/'sources'/descriptor['key'])
    if (outer.stat().st_size != descriptor['size'] or outer.stat().st_size>550_000_000 or
            descriptor['checksum'] != 'md5:'+publisher_digest(outer,'md5')):
        raise ValueError('DataHub publisher archive checksum/size differs')
    rows = []
    with zipfile.ZipFile(outer) as archive, tempfile.TemporaryDirectory(prefix='datahub-inner-',dir=output) as scratch:
        choices = [i for i in archive.infolist() if i.filename ==
            'LumpySkinDisease_DataHub/data-processed/lumpy_unbalanced.zip']
        if len(choices)!=1 or choices[0].file_size>200_000_000:
            raise ValueError('Expected one bounded unbalanced source archive')
        inner = Path(scratch)/'unbalanced.zip'
        with archive.open(choices[0]) as stream: store_stream(stream,inner,max_bytes=200_000_000)
        with zipfile.ZipFile(inner) as photos:
            members = image_members(photos,max_bytes=400_000_000)
            for item in members:
                identity = 'datahub110-' + hashlib.sha256(item.filename.encode()).hexdigest()[:20]
                path = contained_path(output,output/'images'/'datahub'/(identity+PurePosixPath(item.filename).suffix.lower()))
                with photos.open(item) as stream: store_stream(stream,path,max_bytes=15_000_000)
                rows.append(dict(image_id=identity,relative_path=path.relative_to(output/'images').as_posix(),
                    source='https://zenodo.org/records/11003967',source_label='DataHub_unbalanced_source_only',
                    source_group='datahub11003967-unknown-animal-source',author='; '.join(authors),
                    license='https://creativecommons.org/licenses/by/4.0/',rights_review_status='PENDING_SOURCE_PROVENANCE',
                    archive_member=item.filename,nested_archive=choices[0].filename,
                    source_metadata_sha256=file_digest(record_path),download_sha256=file_digest(path)))
    save_collection_rows(output/'source-images.csv',rows)
    write_json(output/'collection-receipt.json',dict(status='COLLECTED_REVIEW_ONLY',images=len(rows),
        source_labels=dict(Counter(r['source_label'] for r in rows)),publisher_archive_md5=descriptor['checksum'],
        publisher_archive_sha256=file_digest(outer),balanced_subset_imported=False,
        notebooks_executed=False,labels_approved=0,training_performed=False))
    print(f'DataHub: {len(rows)} unbalanced-source images imported; no label approval',flush=True)


def prepare_known(output, old_manifest, old_archive, v1_inventory):
    rows = read_csv(old_manifest) + read_csv(v1_inventory)
    failures = []
    with tempfile.TemporaryDirectory(prefix='known-fmd-', dir=output) as scratch:
        scratch = Path(scratch)
        with zipfile.ZipFile(old_archive) as archive:
            for item in image_members(archive):
                if 'foot-and-mouth' not in PurePosixPath(item.filename).parts:
                    continue
                identity = 'known-fmd-' + hashlib.sha256(item.filename.encode()).hexdigest()[:20]
                path = scratch / (identity + '.jpg')
                with archive.open(item) as stream:
                    store_stream(stream, path, max_bytes=15_000_000)
                row = dict(image_id=identity, sha256=file_digest(path), phash='',
                           source_group='old-kaggle-fmd-source', archive_member=item.filename)
                try:
                    row['phash'] = audit_photo(path, scratch, row)['phash']
                except (ValueError, OSError, Image.DecompressionBombError) as error:
                    failures.append(dict(image_id=identity, error=str(error)))
                rows.append(row)
                path.unlink()
    write_csv(output / 'known-manifest-v2.csv', rows)
    if failures:
        write_csv(output / 'known-baseline-failures.csv', failures)
    write_json(output / 'known-baseline-receipt.json', dict(rows=len(rows), phash_failures=len(failures),
        old_manifest_sha256=file_digest(old_manifest), old_archive_sha256=file_digest(old_archive),
        v1_inventory_sha256=file_digest(v1_inventory)))
    return rows


def link_reference_groups(rows, known, near):
    references = {row['image_id']: row for row in known}
    owners, links = {}, list(near)
    result = []
    for row in rows:
        tokens = set()
        for identity in row.get('known_overlap_ids', '').split(';'):
            if identity:
                tokens.add('image:' + identity)
                reference = references.get(identity, {})
                group = reference.get('group_id') or reference.get('source_group')
                if group:
                    tokens.add('reference-group:' + group)
        for token in tokens:
            if token in owners:
                links.append((owners[token], row['image_id']))
            else:
                owners[token] = row['image_id']
        result.append(dict(row, reference_group_links=';'.join(sorted(tokens))))
    return group_images(result, links)


def audit(output, old_manifest, old_archive, v1_inventory, extra_inventories=()):
    output = Path(output)
    for name in ('review-inventory.csv', 'audit-receipt.json', 'contact-sheets',
                 'known-manifest-v2.csv', 'known-baseline-receipt.json',
                 'known-baseline-failures.csv', 'decode-failures.csv'):
        if (output / name).exists():
            raise FileExistsError(output / name)
    known = prepare_known(output, old_manifest, old_archive, v1_inventory)
    for inventory in extra_inventories:
        known.extend(read_csv(inventory))
    rows, failures = [], []
    for source in read_csv(output / 'source-images.csv'):
        try:
            rows.append(audit_photo(output / 'images' / source['relative_path'], output / 'images', source))
        except (ValueError, OSError, Image.DecompressionBombError) as error:
            failures.append(dict(image_id=source['image_id'], error=str(error)))
    rows, near = attach_overlap(rows, known)
    rows = link_reference_groups(rows, known, near)
    save_collection_rows(output / 'review-inventory.csv', rows)
    if failures:
        write_csv(output / 'decode-failures.csv', failures)
    contact_sheets(output / 'images', rows, output / 'contact-sheets')
    receipt = dict(status='REVIEW_PENDING_NOT_DATA_READY', images=len(rows),
        decode_failures=len(failures), source_labels=dict(Counter(row['source_label'] for row in rows)),
        known_overlap_images=sum(bool(row['known_overlap_ids']) for row in rows),
        near_duplicate_pairs=len(near), groups=len({row['group_id'] for row in rows}),
        known_rows=len(known), inventory_sha256=file_digest(output / 'review-inventory.csv'),
        known_manifest_sha256=file_digest(output / 'known-manifest-v2.csv'),
        extra_reference_inventories=[dict(path=str(path),sha256=file_digest(path)) for path in extra_inventories],
        scope_labels_approved=0, fresh_holdout_approved=0, training_performed=False)
    write_json(output / 'audit-receipt.json', receipt)
    print(json.dumps(receipt, indent=2), flush=True)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('command', choices=('collect', 'previews', 'import-datahub', 'audit'))
    parser.add_argument('--output', required=True)
    parser.add_argument('--no-fmd', action='store_true')
    parser.add_argument('--resume', action='store_true')
    parser.add_argument('--category', action='append')
    parser.add_argument('--old-manifest')
    parser.add_argument('--old-archive')
    parser.add_argument('--v1-inventory')
    parser.add_argument('--extra-inventory',action='append',default=[])
    parser.add_argument('--metadata-cache')
    args = parser.parse_args()
    if args.command == 'collect':
        collect(args.output, args.category or CATEGORIES, include_fmd=not args.no_fmd, resume=args.resume)
    elif args.command == 'previews':
        if args.resume: parser.error('preview collection requires a new output root')
        collect_previews(args.output,args.category or CATEGORIES,metadata_cache=args.metadata_cache)
    elif args.command == 'import-datahub':
        import_datahub(args.output)
    else:
        if not all((args.old_manifest, args.old_archive, args.v1_inventory)):
            parser.error('audit requires --old-manifest --old-archive --v1-inventory')
        audit(args.output, args.old_manifest, args.old_archive, args.v1_inventory, args.extra_inventory)


if __name__ == '__main__':
    main()
