import type { MetadataRoute } from 'next';
import { SITE_URL } from '@/lib/site-locale';

export const dynamic = 'force-static';

export default function robots(): MetadataRoute.Robots {
  return {
    rules: [
      {
        userAgent: '*',
        allow: '/',
        // В /downloads/ лежат прошивки и APK — десятки мегабайт на каждый
        // релиз. Искать их всё равно приходят на страницу загрузки, а качать
        // их роботами незачем: это только трафик сервера.
        // /admin/ — управление картой сети, закрыто паролем
        disallow: ['/downloads/', '/admin/'],
      },
    ],
    sitemap: `${SITE_URL}/sitemap.xml`,
  };
}
