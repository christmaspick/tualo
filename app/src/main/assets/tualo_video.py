"""Public Douyin share pages and Reddit's direct video manifests."""
import json
import re
from urllib.parse import urlsplit

from yt_dlp.extractor.common import InfoExtractor
from yt_dlp.utils import ExtractorError, int_or_none


class TualoDouyinIE(InfoExtractor):
    IE_NAME = 'TualoDouyin'
    _VALID_URL = r'https://www\.douyin\.com/video/(?P<id>[0-9]+)'
    _UA = 'Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0.0.0 Mobile Safari/537.36'

    @staticmethod
    def _media(urls):
        for url in urls or []:
            if not isinstance(url, str):
                continue
            parsed = urlsplit(url)
            if (parsed.scheme == 'https' and parsed.netloc == parsed.hostname
                    and parsed.hostname and parsed.hostname.endswith((
                        '.snssdk.com', '.douyin.com', '.douyinvod.com', '.douyinpic.com',
                        '.amemv.com', '.byteimg.com', '.zjcdn.com'))):
                return url

    def _real_extract(self, url):
        video_id = self._match_id(url)
        page = f'https://www.iesdouyin.com/share/video/{video_id}/'
        headers = {'User-Agent': self._UA, 'Referer': 'https://www.douyin.com/'}
        html = self._download_webpage(page, video_id, headers=headers)
        marker = re.search(r'\b_ROUTER_DATA\s*=\s*(?=\{)', html)
        if not marker:
            raise ExtractorError('Douyin share page unavailable', expected=True)
        try:
            payload, _ = json.JSONDecoder().raw_decode(html, marker.end())
            item = next(x for block in payload['loaderData'].values() if isinstance(block, dict)
                        for x in (block.get('videoInfoRes') or {}).get('item_list', [])
                        if str(x.get('aweme_id')) == video_id)
            video = item.get('video') or {}
        except (KeyError, TypeError, ValueError, AttributeError, StopIteration):
            raise ExtractorError('Douyin share page unavailable', expected=True)
        formats = []
        for data in [video, *(video.get('bit_rate') or [])]:
            addr = data.get('play_addr') or {}
            media = self._media(addr.get('url_list'))
            if media and not any(f['url'] == media for f in formats):
                formats.append({
                    'url': media, 'ext': 'mp4',
                    'width': int_or_none(data.get('width') or addr.get('width')),
                    'height': int_or_none(data.get('height') or addr.get('height')),
                    'tbr': int_or_none(data.get('bit_rate'), scale=1000),
                })
        if not formats or item.get('images'):
            raise ExtractorError('Douyin share page unavailable', expected=True)
        return {
            'id': video_id, 'title': item.get('desc') or f'Douyin_{video_id}',
            'formats': formats, 'http_headers': headers,
            'thumbnail': self._media((video.get('cover') or {}).get('url_list')),
            'duration': int_or_none(video.get('duration'), scale=1000),
        }


class TualoRedditIE(InfoExtractor):
    IE_NAME = 'TualoReddit'
    _VALID_URL = r'https://v\.redd\.it/(?P<id>[a-zA-Z0-9]+)'
    def _real_extract(self, url):
        media_id = self._match_id(url)
        root = f'https://v.redd.it/{media_id}'
        formats = self._extract_mpd_formats(
            f'{root}/DASHPlaylist.mpd', media_id, fatal=False)
        if not formats or not any(f.get('acodec') != 'none' for f in formats):
            formats.extend(self._extract_m3u8_formats(
                f'{root}/HLSPlaylist.m3u8', media_id, 'mp4', fatal=False))
        if not formats:
            raise ExtractorError('Reddit video unavailable', expected=True)
        return {'id': media_id, 'title': f'Reddit_{media_id}', 'formats': formats}
