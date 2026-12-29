"""Public Douyin share pages and Reddit's direct video manifests."""
import json
import re
from urllib.parse import urlsplit

from yt_dlp.extractor.common import InfoExtractor
from yt_dlp.extractor.tiktok import TikTokIE
from yt_dlp.utils import ExtractorError, int_or_none


def clean_playback(url):
    parts = urlsplit(url)
    return (parts.scheme == 'https' and 'playwm' not in parts.path.lower()
            and not re.search(r'(?i)[?&](?:watermark|wm)=(?:1|true)(?:&|$)', url))


class TualoTikTokIE(TikTokIE):
    IE_NAME = 'TualoTikTok'

    def _real_extract(self, url):
        result = super()._real_extract(url)
        result['formats'] = [
            fmt for fmt in result.get('formats', [])
            if not fmt.get('format_id', '').startswith('download')
            and 'watermark' not in (fmt.get('format_note') or '').lower()
            and fmt.get('vcodec') != 'none' and clean_playback(fmt['url'])]
        if not result['formats']:
            raise ExtractorError('Clean playback unavailable', expected=True)
        return result

    def _parse_aweme_video_web(self, aweme_detail, *args, **kwargs):
        if (aweme_detail.get('imagePost') or {}).get('images'):
            raise ExtractorError('Tualo photo album', expected=True)
        return super()._parse_aweme_video_web(aweme_detail, *args, **kwargs)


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
            media = self._media(u for u in addr.get('url_list') or []
                                if isinstance(u, str) and clean_playback(u))
            key = addr.get('uri')
            if not media and isinstance(key, str) and re.fullmatch(r'[A-Za-z0-9_-]{8,100}', key):
                ratio = min(int_or_none(data.get('width')) or 720,
                            int_or_none(data.get('height')) or 720)
                if ratio not in (360, 480, 540, 720, 1080, 1440, 2160):
                    ratio = 720
                media = f'https://aweme.snssdk.com/aweme/v1/play/?video_id={key}&ratio={ratio}p&line=0'
            if media and not any(f['url'] == media for f in formats):
                formats.append({
                    'url': media, 'ext': 'mp4',
                    'width': int_or_none(data.get('width') or addr.get('width')),
                    'height': int_or_none(data.get('height') or addr.get('height')),
                    'tbr': int_or_none(data.get('bit_rate'), scale=1000),
                })
        if item.get('images'):
            raise ExtractorError('Tualo photo album', expected=True)
        if not formats:
            raise ExtractorError('Clean playback unavailable', expected=True)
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
