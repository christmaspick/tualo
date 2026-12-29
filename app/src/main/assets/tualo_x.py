"""Expose the original post's media before TwitterIE filters out photos."""
from yt_dlp.extractor.twitter import TwitterIE


class TualoMediaIE(TwitterIE):
    IE_NAME = "TualoMedia"

    def _real_extract(self, url):
        post_id = self._match_id(url)
        status = self._extract_status(post_id)
        media = (status.get('extended_entities') or {}).get('media') or []
        return {
            'id': post_id,
            'title': post_id,
            'formats': [],
            'tualo_media': {'id_str': post_id, 'mediaDetails': media, 'possibly_sensitive': status.get('possibly_sensitive', False)},
        }
