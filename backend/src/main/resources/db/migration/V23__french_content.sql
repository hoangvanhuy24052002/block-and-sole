-- Phase 16a: French text for the content the store starts with (D110, D111). Drafted for the owner to review;
-- the policy pages stay marked "needs legal review" in both languages. Each row is only filled in when its
-- French is still empty, so nothing an admin has written is replaced.

-- ---------------------------------------------------------------------------------------------
-- Homepage rails and the rewards invitation
-- ---------------------------------------------------------------------------------------------
UPDATE content_section s SET headline_fr = v.headline, body_fr = COALESCE(s.body_fr, v.body)
FROM (VALUES
    ('rail-new-arrivals',  'Nouveautés', NULL),
    ('rail-categories',    'Magasiner par catégorie', NULL),
    ('rail-trending',      'Populaires en ce moment', 'Choisis par notre équipe cette semaine.'),
    ('rail-upcoming',      'Lancements à venir', NULL),
    ('rail-brands',        'Marques vedettes', NULL),
    ('rail-sale',          'Offres spéciales', NULL),
    ('rewards-invitation', 'Récompenses Block & Sole',
     'Accumulez des points sur chaque paire, montez de niveau en magasinant et utilisez vos points sur votre prochaine commande.')
) AS v(section_key, headline, body)
WHERE s.section_key = v.section_key AND s.headline_fr IS NULL;

-- ---------------------------------------------------------------------------------------------
-- FAQ, matched on the English question the store started with
-- ---------------------------------------------------------------------------------------------
UPDATE faq_entry f SET question_fr = v.q, answer_fr = v.a
FROM (VALUES
    ('How do I track my order?', 'Comment suivre ma commande?',
     'Vous êtes connecté? Ouvrez Compte, puis Commandes, pour voir chaque étape et vos liens de suivi. Vous avez payé comme invité? Utilisez Suivre une commande avec votre numéro de commande et l’adresse courriel utilisée.'),
    ('Can I cancel my order?', 'Puis-je annuler ma commande?',
     'Vous pouvez annuler toute la commande depuis sa page jusqu’à ce que nous l’emballions. Si vous avez déjà payé, nous remboursons le montant complet sur votre mode de paiement d’origine. Une fois emballée, la commande ne peut plus être annulée.'),
    ('How much is delivery?', 'Combien coûte la livraison?',
     'La livraison standard coûte 9,99 $ et est gratuite sur les commandes de 99 $ ou plus après rabais. La livraison express coûte 19,99 $. Le ramassage en magasin est gratuit.'),
    ('Do you deliver outside Canada?', 'Livrez-vous à l’extérieur du Canada?',
     'Pas encore. Nous livrons seulement à des adresses au Canada, et les prix sont en dollars canadiens.'),
    ('How does pickup in store work?', 'Comment fonctionne le ramassage en magasin?',
     'Choisissez le ramassage en magasin au paiement. Nous vous écrivons quand votre commande est prête. Apportez une pièce d’identité avec photo : nous la vérifions avant de vous remettre la commande.'),
    ('Which payment methods do you accept?', 'Quels modes de paiement acceptez-vous?',
     'Vous pouvez payer avec les cartes et les modes de paiement affichés au paiement. Les paiements sont traités par notre fournisseur de paiement, et les données de votre carte n’atteignent jamais nos serveurs.'),
    ('How do promo codes work?', 'Comment fonctionnent les codes promo?',
     'Entrez un code dans votre sac. Un seul code peut être utilisé par commande, et certains codes exigent un achat minimum ou s’appliquent seulement à certains articles. Les offres automatiques sont ajoutées pour vous, avec leur nom affiché dans votre sac.'),
    ('What is your return policy?', 'Quelle est votre politique de retour?',
     'Vous pouvez retourner les articles non portés dans les 30 jours suivant la livraison. Lisez notre politique de retour pour les détails.'),
    ('How do I find my size?', 'Comment trouver ma pointure?',
     'Utilisez le guide des pointures sur n’importe quelle page de produit, ou la page Guide des pointures. Il convertit les pointures américaines, britanniques, européennes et en centimètres.'),
    ('Do I need an account to order?', 'Ai-je besoin d’un compte pour commander?',
     'Non. Vous pouvez payer comme invité. Un compte vous permet de suivre vos commandes, d’enregistrer vos adresses et de garder une liste de souhaits.'),
    ('How do I reset my password?', 'Comment réinitialiser mon mot de passe?',
     'Choisissez « Mot de passe oublié » sur la page de connexion et nous vous enverrons un lien par courriel. Le lien fonctionne une seule fois et expire après peu de temps.'),
    ('Can I exchange for another size?', 'Puis-je échanger pour une autre pointure?',
     'Oui. Commencez un retour depuis la page de votre commande (ou Suivre une commande si vous êtes invité), choisissez Échange et la nouvelle pointure du même modèle. Nous réservons la nouvelle pointure dès que nous approuvons l’échange et l’expédions quand votre paire nous parvient. C’est sans frais.'),
    ('Are your shoes authentic?', 'Vos chaussures sont-elles authentiques?',
     'Oui. Tout ce que nous vendons provient des marques ou de leurs distributeurs autorisés, jamais de revendeurs. Si quelque chose semble anormal avec votre paire, ouvrez une demande d’assistance avec des photos et nous examinerons la situation.'),
    ('How do I contact customer care?', 'Comment joindre le service à la clientèle?',
     'Utilisez le formulaire de contact sous Aide, ou ouvrez une demande depuis Compte, puis Assistance. Nous répondons par courriel, habituellement en un jour ouvrable. Les clients connectés peuvent suivre toutes leurs demandes dans leur compte.'),
    ('Which stores offer pickup?', 'Quels magasins offrent le ramassage?',
     'Trouver un magasin indique chaque magasin, ses heures et s’il offre le ramassage. Vous choisissez le magasin au paiement.')
) AS v(question, q, a)
WHERE f.question = v.question AND f.question_fr IS NULL;

-- ---------------------------------------------------------------------------------------------
-- Footer links, matched on their address
-- ---------------------------------------------------------------------------------------------
UPDATE footer_link l SET label_fr = v.label
FROM (VALUES
    ('/new-arrivals',   'Nouveautés'),
    ('/men',            'Hommes'),
    ('/women',          'Femmes'),
    ('/kids',           'Enfants'),
    ('/sale',           'Soldes'),
    ('/brands',         'Marques de A à Z'),
    ('/gift-cards',     'Cartes-cadeaux'),
    ('/track-order',    'Suivre une commande'),
    ('/help/faq',       'FAQ'),
    ('/help/shipping',  'Livraison'),
    ('/help/returns',   'Retours'),
    ('/size-guide',     'Guide des pointures'),
    ('/help/draws',     'Règlement des tirages'),
    ('/help/contact',   'Nous joindre'),
    ('/stores',         'Trouver un magasin'),
    ('/help/privacy',   'Confidentialité'),
    ('/help/terms',     'Conditions de vente')
) AS v(href, label)
WHERE l.href = v.href AND l.label_fr IS NULL;

-- ---------------------------------------------------------------------------------------------
-- Policy pages. The English privacy page also gains the two new choices (D113, D114) when it is still
-- the text the store started with.
-- ---------------------------------------------------------------------------------------------
UPDATE content_page SET body = replace(body, '## Your choices
Contact us to ask about the information we hold about you.', '## Your choices
Download a copy of your data at any time from Account, then Privacy. You can also delete your account there. We keep orders, invoices and refunds for 7 years because tax law requires it, with your name and contact details removed.
Contact us to ask about the information we hold about you.'), version = version + 1, updated_at = now()
WHERE slug = 'privacy' AND body LIKE '%## Your choices
Contact us to ask about the information we hold about you.';

UPDATE content_page p SET title_fr = v.title, body_fr = v.body
FROM (VALUES
    ('shipping', 'Livraison', $fr$## Où nous livrons
Nous livrons à des adresses au Canada. Les prix sont en dollars canadiens.

## Options de livraison
- Livraison standard : 9,99 $, gratuite sur les commandes de 99 $ ou plus après rabais.
- Livraison express : 19,99 $.
- Ramassage en magasin : gratuit. Nous vous écrivons quand votre commande est prête.

## Suivi
Quand votre commande est expédiée, nous vous envoyons un lien de suivi par courriel. Vous pouvez aussi suivre chaque étape depuis la page de votre commande ou avec Suivre une commande.$fr$),
    ('returns', 'Retours', $fr$## Notre promesse
Vous pouvez retourner les articles non portés, dans leur état d’origine, dans les 30 jours suivant la livraison ou le ramassage.

## Comment retourner
Commencez un retour depuis la page de votre commande, ou depuis Suivre une commande si vous avez payé comme invité. Choisissez les articles et indiquez-nous pourquoi.
Une fois le retour approuvé, postez les articles à vos frais avec votre numéro de retour sur le colis, ou rapportez-les gratuitement dans n’importe quel magasin Block & Sole.

## Échanges
Vous pouvez échanger une paire contre une autre pointure du même modèle. Nous réservons la nouvelle pointure quand nous approuvons l’échange et l’expédions dès que votre paire nous parvient. C’est sans frais.

## Remboursements
Nous remboursons ce que vous avez payé pour chaque article, avec sa part des taxes, une fois les articles reçus et vérifiés. Les frais de livraison sont remboursés seulement si l’article était endommagé, défectueux ou différent de votre commande. Il n’y a aucuns frais de remise en stock.
Les remboursements retournent sur le mode de paiement d’origine : la carte d’abord, puis la carte-cadeau.

## Ventes finales
Les cartes-cadeaux sont des ventes finales.$fr$),
    ('privacy', 'Confidentialité', $fr$## Ce que nous recueillons
Nous recueillons les renseignements que vous nous donnez pour créer un compte et traiter vos commandes : votre nom, votre adresse courriel, votre adresse de livraison et l’historique de vos commandes. Les données de carte sont traitées par notre fournisseur de paiement et n’atteignent jamais nos serveurs.

## Comment nous les utilisons
Nous utilisons vos renseignements pour traiter vos commandes, envoyer les courriels liés aux commandes et au compte, et protéger votre compte.

## Vos choix
Téléchargez une copie de vos données en tout temps depuis Compte, puis Confidentialité. Vous pouvez aussi y supprimer votre compte. Nous conservons les commandes, factures et remboursements pendant 7 ans, comme l’exige la loi fiscale, sans votre nom ni vos coordonnées.
Écrivez-nous pour en savoir plus sur les renseignements que nous détenons à votre sujet.$fr$),
    ('terms', 'Conditions de vente', $fr$## Prix
Les prix sont en dollars canadiens. Les taxes sont calculées au paiement selon l’adresse de livraison, ou l’adresse du magasin pour le ramassage.

## Commandes
Une commande est confirmée dès que le paiement est reçu. Nous pouvons annuler une commande si un article n’est plus disponible; tout paiement est alors remboursé en entier.

## Promotions
Un seul code promo peut être utilisé par commande. Les offres ne sont pas échangeables contre de l’argent.$fr$),
    ('draws', 'Règlement des tirages de lancement', $fr$## Qui peut participer
Les tirages sont ouverts aux membres Block & Sole dont l’adresse courriel est confirmée. Vous devez être connecté pour participer. Les comptes du personnel ne peuvent pas participer.

## Comment participer
Choisissez votre pointure sur la page du lancement et inscrivez-vous pendant que le tirage est ouvert. Vous pouvez changer de pointure ou vous retirer jusqu’à la fermeture du tirage. Chaque compte peut participer une seule fois à un tirage.

## Comment les gagnants sont choisis
À la fermeture des inscriptions, un ordinateur place toutes les inscriptions de chaque pointure dans un ordre aléatoire à l’aide d’un générateur de nombres aléatoires sécurisé. Chaque inscription pour une pointure a la même chance. Personne chez Block & Sole ne peut choisir ou changer les gagnants, et relancer le tirage ne change rien.
Les premières inscriptions de l’ordre gagnent, une paire chacune, selon le nombre de paires disponibles dans cette pointure. Les autres sont placées sur la liste d’attente de cette pointure, dans le même ordre aléatoire.

## Payer votre paire
Si vous gagnez, nous vous réservons une paire pendant 24 heures et l’ajoutons à votre sac. Payez comme d’habitude avant l’heure indiquée dans votre courriel. La limite de paires par client du lancement s’applique toujours.
Si vous ne payez pas à temps, la paire passe à la personne suivante sur la liste d’attente, qui a aussi 24 heures.

## Après le tirage
Quand chaque paire réservée est payée ou que la liste d’attente est épuisée, nous avertissons toutes les personnes qui n’ont pas obtenu de paire. Les paires restantes sont alors mises en vente selon le principe du premier arrivé, premier servi.

## Questions
Une question sur un tirage? Écrivez-nous avant la fermeture du tirage.$fr$)
) AS v(slug, title, body)
WHERE p.slug = v.slug AND p.title_fr IS NULL;

-- ---------------------------------------------------------------------------------------------
-- Store text settings in French (empty shows the English)
-- ---------------------------------------------------------------------------------------------
INSERT INTO setting (setting_key, value, description, is_public) VALUES
    ('store.slogan.fr', 'LA CULTURE. LE CONFORT. LA SEMELLE.', 'French slogan; empty shows the English', TRUE),
    ('store.delivery-note.fr', 'Livraison standard gratuite sur les commandes de 99 $ ou plus. Retours gratuits dans les 30 jours.',
     'French delivery note; empty shows the English', TRUE)
ON CONFLICT (setting_key) DO NOTHING;
UPDATE setting SET value = 'Livraison standard gratuite sur les commandes de 99 $ ou plus'
WHERE setting_key = 'store.announcement.fr' AND value = ''
  AND EXISTS (SELECT 1 FROM setting WHERE setting_key = 'store.announcement'
              AND value = 'Free standard shipping on orders of $99 or more');
