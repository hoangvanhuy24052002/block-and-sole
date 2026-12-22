-- Phase 17c: the privacy page says how long encrypted backups can still hold deleted data (D141). Added only below
-- the sentences the store started with (V23), so nothing an admin has written changes. The page stays marked
-- "needs legal review".
UPDATE content_page SET body = replace(body, 'with your name and contact details removed.
Contact us to ask', 'with your name and contact details removed.
Data you delete can stay in our encrypted backups for up to about four months. We use backups only to rebuild the store after a failure.
Contact us to ask'), version = version + 1, updated_at = now()
WHERE slug = 'privacy' AND NOT legal_reviewed AND body LIKE '%with your name and contact details removed.
Contact us to ask%';

UPDATE content_page SET body_fr = replace(body_fr, 'sans votre nom ni vos coordonnées.
Écrivez-nous', 'sans votre nom ni vos coordonnées.
Les données que vous supprimez peuvent rester dans nos sauvegardes chiffrées pendant environ quatre mois au maximum. Nous utilisons ces sauvegardes seulement pour rétablir la boutique après une panne.
Écrivez-nous'), version = version + 1, updated_at = now()
WHERE slug = 'privacy' AND NOT legal_reviewed AND body_fr LIKE '%sans votre nom ni vos coordonnées.
Écrivez-nous%';
