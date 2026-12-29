"""Keep Bilibili's published DASH mirrors available for yt-dlp format checks."""
from urllib.parse import parse_qs, urlsplit
from yt_dlp.utils import ExtractorError, int_or_none
from yt_dlp.extractor.bilibili import BiliBiliIE


def with_mirrors(formats, dash):
    mirrors = {}
    for kind in ('audio', 'video'):
        for track in dash.get(kind) or []:
            base = track.get('baseUrl') or track.get('base_url')
            urls = track.get('backupUrl') or track.get('backup_url') or []
            if base and isinstance(urls, list):
                mirrors[base] = urls
    result = []
    for fmt in formats:
        base = fmt.get('url')
        seen = {base}
        result.append(fmt)
        for index, url in enumerate(mirrors.get(base, []), 1):
            if not isinstance(url, str) or url in seen:
                continue
            parsed = urlsplit(url)
            if (parsed.scheme != 'https' or parsed.netloc != parsed.hostname
                    or not (parsed.hostname or '').endswith(('.bilivideo.com', '.bilivideo.cn',
                                                              '.akamaized.net', '.bilibili.com'))):
                continue
            seen.add(url)
            result.append({**fmt, 'url': url, 'source_preference': -index,
                           'format_id': f"{fmt.get('format_id') or 'dash'}-cdn{index}"})
    return result


class TualoBiliIE(BiliBiliIE, plugin_name='tualo'):
    def extract_formats(self, play_info):
        return with_mirrors(super().extract_formats(play_info), play_info.get('dash') or {})

    def _real_extract(self, url):
        fallback = self._configuration_arg('single_mp4', ie_key='BiliBili')
        if not fallback:
            return super()._real_extract(url)

        # The public HTML5 endpoint can return a single MP4 with both tracks.
        prefix, number = self._match_valid_url(url).group('prefix', 'id')
        key = 'bvid' if prefix.upper() == 'BV' else 'aid'
        vid = f'BV{number}' if key == 'bvid' else number
        part = int_or_none(parse_qs(urlsplit(url).query).get('p', ['1'])[0])
        headers = {'Referer': url}
        pages = self._download_json(
            'https://api.bilibili.com/x/player/pagelist', vid, headers=headers,
            query={key: vid, 'jsonp': 'jsonp'}).get('data') or []
        page = next((p for p in pages if int_or_none(p.get('page')) == part), None)
        if not page or not page.get('cid'):
            raise ExtractorError('Bilibili part unavailable', expected=True)
        payload = self._download_json(
            'https://api.bilibili.com/x/player/playurl', vid, headers=headers,
            query={key: vid, 'cid': page['cid'], 'qn': fallback[0], 'fnval': 1, 'platform': 'html5'})
        data = payload.get('data') or {}
        tracks = data.get('durl') or []
        if (len(tracks) != 1 or not str(data.get('format')).startswith('mp4')
                or data.get('is_preview') or not tracks[0].get('url')):
            raise ExtractorError('Bilibili single MP4 unavailable', expected=True)
        track = tracks[0]
        duration = int_or_none(track.get('length'), scale=1000)
        if duration and duration + 3 < (int_or_none(page.get('duration')) or 0):
            raise ExtractorError('Bilibili preview only', expected=True)
        source = track['url']
        height = {16: 360, 32: 480, 64: 720, 80: 1080}.get(data.get('quality'))
        fmt = {'url': source, 'format_id': 'html5', 'ext': 'mp4', 'height': height,
               'filesize': int_or_none(track.get('size'))}
        formats = with_mirrors([fmt], {'video': [dict(track, baseUrl=source)]})
        formats = [f for f in formats if f['url'].startswith('https://')]
        if not formats:
            raise ExtractorError('Bilibili single MP4 unavailable', expected=True)
        return {'id': f'{vid}_p{part}', 'title': page.get('part') or vid,
                'duration': duration, 'formats': formats, 'http_headers': headers}
