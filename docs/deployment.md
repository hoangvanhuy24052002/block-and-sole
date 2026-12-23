# Deployment guide

How to put Block & Sole on a real server, keep it running, and get it back after a disaster. The choices behind it are D126–D141 in [DECISIONS.md](DECISIONS.md). What must be finished before the shop opens is in [launch-checklist.md](launch-checklist.md).

**What has been proven, and what has not.** The shop was started, backed up, deleted and restored on a developer's computer with this same set-up. No real server, certificate, Amazon account or GitHub release has been used yet. Steps marked **(first time)** have never been run for real: go slowly there, and correct this guide if something differs.

## 1. How it fits together

One Linux server runs everything with Docker. Only Caddy can be reached from the internet.

| Part | Job | Keeps data in |
|---|---|---|
| Caddy | HTTPS, certificates | `caddy-data` |
| frontend (nginx) | the website, passes `/api` on | nothing |
| backend | the shop itself | `media` (product photos), `private-files` (customers' support photos) |
| PostgreSQL | accounts, orders, stock, bags | `postgres-data` |
| Redis | who is signed in, short-lived copies of pages | `redis-data` |

A website-only host such as Vercel cannot run this: the shop needs a Java program, two databases and stored files that run all the time.

## 2. Accounts you need

| Account | For | Notes |
|---|---|---|
| AWS | server (Lightsail), email (SES), backups (S3) | Turn on two-step sign-in for the main account. Set a budget alert. |
| Domain registrar | `blockandsole.ca` or another name | You need to be able to edit its DNS records. |
| Stripe | card payments | Real payments need an activated account. |
| GitHub | builds the releases, stores the two private images | Already in use. |
| Healthchecks.io | emails you when backups stop | The free plan is enough. It gets a signal, no shop data. |
| Password manager | every secret below | **Not optional.** See section 4. |

Ask for SES production access early: AWS has to approve it (section 6).

## 3. The server (first time)

1. In Lightsail, region **Canada (Central), Montreal**, create an instance: Linux, OS only, the newest Ubuntu LTS, dual-stack, **4 GB memory** or more.
2. Attach a **static IP**. Without it the address changes when the server is stopped.
3. Under Networking, set the IPv4 firewall:

| Port | Who | Why |
|---|---|---|
| 22 TCP | your own IP address only | managing the server |
| 80 TCP | everyone | sent on to HTTPS, and needed for certificates |
| 443 TCP | everyone | the shop |
| 443 UDP | everyone | HTTP/3 (optional) |

4. Under the IPv6 firewall, delete every rule, and **never publish an AAAA record**. With Docker, visitors on IPv6 can all look like the server itself, and one person's failed sign-ins would then block everyone.
5. Connect with SSH and install Docker Engine with the Compose plugin from Docker's own repository: follow <https://docs.docker.com/engine/install/ubuntu/>. Then:

```bash
sudo usermod -aG docker ubuntu    # then sign out and in again
docker compose version            # must work without sudo
```

6. Leave Ubuntu's automatic security updates on. Now and then the server asks for a restart: `sudo reboot`. The shop comes back by itself and people stay signed in.

### Get the files

The server needs `compose.prod.yaml` and the `deploy` folder. Make a key that can only read this one repository:

```bash
ssh-keygen -t ed25519 -f ~/.ssh/id_ed25519 -N ""
cat ~/.ssh/id_ed25519.pub         # GitHub → repository → Settings → Deploy keys → Add; do not allow write access
sudo mkdir /opt/block-and-sole && sudo chown ubuntu:ubuntu /opt/block-and-sole
git clone git@github.com:hoangvanhuy24052002/block-and-sole.git /opt/block-and-sole
```

Let the server download the two private images. On GitHub make a **personal access token (classic)** with only `read:packages` (GitHub's package store accepts no other kind), then:

```bash
docker login ghcr.io -u YOUR-GITHUB-NAME     # paste the token when it asks for a password
```

Write down when the token expires. After that date updates fail; the running shop is not affected.

## 4. Secrets and settings

All settings live in one file on the server, `/opt/block-and-sole/.env`:

```bash
cd /opt/block-and-sole
cp deploy/env.example .env && chmod 600 .env
nano .env
```

[deploy/env.example](../deploy/env.example) explains each line and how to make each password.

**Keep a copy of the finished file in your password manager, and update it after every change.** It is not in the backups. Two values can never be recovered:

- `BACKUP_PASSWORD`: without it no backup can be opened, by anyone.
- `MFA_ENCRYPTION_KEY`: without it every staff member has to set up two-step sign-in again.

Never send these values by email or chat, and never commit them. If one leaks, change it: Stripe, SES and S3 keys in their own consoles, then in `.env`, then `docker compose -f compose.prod.yaml up -d --wait`. `DB_PASSWORD` counts only when the database is first created, so changing it later also needs `ALTER USER` in PostgreSQL. Do not change `MFA_ENCRYPTION_KEY`.

The shop refuses to start with unsafe settings and names the setting in the log (D132).

## 5. Domain

At your registrar, add two **A** records to the static IP: one for `www`, one for the bare domain. No AAAA record. Check before starting the shop:

```bash
dig +short www.blockandsole.ca A      # your static IP
dig +short www.blockandsole.ca AAAA   # must print nothing
```

Caddy asks for certificates as soon as it starts. If the domain does not point to the server yet, that fails, and repeated failures are limited for a while.

## 6. Email: Amazon SES (first time)

In the SES console, region **Canada (Central)**. Each region is separate.

1. **Identities → Create identity → Domain.** Add the DKIM records it shows to your DNS. Also set a custom MAIL FROM domain (for example `mail.blockandsole.ca`) and add its records.
2. Add a DMARC record: a TXT record named `_dmarc` with `v=DMARC1; p=none; rua=mailto:YOUR-ADDRESS`. Make it stricter (`p=quarantine`) after a few weeks without problems.
3. **SMTP settings → Create SMTP credentials.** They go in `MAIL_USERNAME` and `MAIL_PASSWORD`. They are not the same as an AWS access key.
4. **Request production access.** Until it is approved you can send only to addresses you verified, at most 200 a day. Say that you send order emails, and marketing only to people who confirmed, with one-click unsubscribe.
5. Check that the account-level suppression list is on for bounces and complaints (the default for new accounts). Look at the bounce and complaint numbers weekly (D136).

## 7. Payments: Stripe

Start with **test** keys, and change to live ones only when the checklist says so.

1. Put the secret and publishable keys in `.env`.
2. In Stripe add a webhook endpoint: `https://www.blockandsole.ca/api/v1/payments/stripe/webhook`, events `payment_intent.succeeded` and `payment_intent.payment_failed`. Its signing secret goes in `STRIPE_WEBHOOK_SECRET`.
3. All three must be from the same mode. Mixed test and live keys stop the shop from starting. Test and live mode each have their own endpoint and secret.

## 8. Backups: S3 (first time)

Set these up **before** the first real order.

### The bucket
1. S3 → Create bucket, region **Canada (Central)**. Block all public access. Turn **Bucket Versioning on**.
2. Management → Create lifecycle rule, for all objects:
   - *Permanently delete noncurrent versions of objects*: after **30** days.
   - A second rule: *Delete expired object delete markers*, and *incomplete multipart uploads* after 7 days.

With this, a file the server deletes or overwrites still exists for 30 days. Someone who takes over the server cannot remove those old versions, because its key is not allowed to.

### The key
IAM → create a user without console access, for example `block-and-sole-backup`, with only this policy (replace `YOUR-BUCKET` twice), then create an access key for it:

```json
{
  "Version": "2012-10-17",
  "Statement": [
    { "Effect": "Allow",
      "Action": ["s3:ListBucket", "s3:GetBucketLocation"],
      "Resource": "arn:aws:s3:::YOUR-BUCKET" },
    { "Effect": "Allow",
      "Action": ["s3:GetObject", "s3:PutObject", "s3:DeleteObject"],
      "Resource": "arn:aws:s3:::YOUR-BUCKET/*" }
  ]
}
```

Never add `s3:DeleteObjectVersion` or `s3:PutLifecycleConfiguration`: they would undo the protection. Fill in the `BACKUP_…` lines of `.env`.

### The signal
On Healthchecks.io add a check: period **1 hour**, grace **2 hours**. Put its ping address in `BACKUP_PING_URL`. It hears from the server only after a complete backup, so silence means trouble, even when the whole server is down.

## 9. First start

1. Make the first release on your own computer. GitHub runs every check and then builds both images (about 15 minutes; watch the Actions page) **(first time)**:

```bash
git tag v1.0.0 && git push origin v1.0.0
```

2. On the server, set `SHOP_VERSION=v1.0.0` in `.env`, then:

```bash
cd /opt/block-and-sole
git fetch --tags && git checkout v1.0.0
docker compose -f compose.prod.yaml up -d --wait
```

3. Invite yourself as the first administrator. This also adds the 88 standard categories:

```bash
docker compose -f compose.prod.yaml run --rm backend --app.setup.admin-email=you@example.com --app.setup.admin-first-name=First --app.setup.admin-last-name=Last
```

The emailed link works for 7 days. If SES has not approved you yet, verify your own address there first.

4. Make the first backup and switch on the timers:

```bash
./deploy/backup.sh
sudo cp deploy/block-and-sole-backup* /etc/systemd/system/
sudo systemctl daemon-reload
sudo systemctl enable --now block-and-sole-backup-hourly.timer block-and-sole-backup-weekly.timer
systemctl list-timers 'block-and-sole*'
```

5. Check from another network: `https://www…` opens with a valid certificate, the bare domain goes to `www`, sign-in works, and the visitor addresses in the log are real ones, not `172.…`:

```bash
docker compose -f compose.prod.yaml logs --tail 20 frontend
```

Then continue with the [launch checklist](launch-checklist.md).

## 10. Updates

On your computer, tag the new version (`v1.0.1`) and wait for GitHub to finish. On the server:

```bash
cd /opt/block-and-sole
git fetch --tags && git checkout v1.0.1
./deploy/update.sh v1.0.1
```

It downloads the images, **makes a backup, and stops there if the backup fails**, then switches. The shop is away for about half a minute; visitors see "being updated" and Stripe repeats its messages by itself. For an urgent fix while S3 cannot be reached: `./deploy/update.sh v1.0.1 --without-backup`.

Now and then, remove images you no longer need. This keeps the last month, so you can still go back:

```bash
docker image prune -a --filter until=720h
```

## 11. Going back

A database change is never undone by an older version. Every change is written so that the version just before it still works (D130), so going back **one** version normally needs no restore:

```bash
cd /opt/block-and-sole
git checkout v1.0.0
./deploy/update.sh v1.0.0
```

Restore the copy made just before the update only if the new version **damaged data**, or if the older one does not start. You then lose every order since that copy, so prefer fixing forward with a new version. Find the copy by its time and version tag with `./deploy/backup.sh list`, then follow section 13.

> Tried on 2026-12-22 ([testing.md](testing.md), B19): the version from before 17c ran on the database of V30, signed a customer in and sold a pair.

## 12. Backups, day to day

| | |
|---|---|
| Runs | every hour, and before each update; a check of the stored data every Sunday |
| Contains | the database and both upload folders, encrypted before they leave the server |
| Does not contain | `.env`, certificates (Caddy gets new ones), Redis (everyone signs in again after a restore) |
| Kept | everything from the last 24 hours, then 24 hourly, 30 daily and 3 monthly copies |
| You can lose | up to one hour of orders |

```bash
./deploy/backup.sh          # one copy now
./deploy/backup.sh list     # what is stored
./deploy/backup.sh check    # test the stored data now
journalctl -u 'block-and-sole-backup@*' --since today
```

**When Healthchecks.io writes to you:** look at that log. The usual causes are a full disk (`df -h`), a changed key, or S3 not answering. Fix it the same day.

## 13. Restoring

### After a disaster: a new server
1. Do sections 3 and 4. Take `.env` from your password manager. Set `SHOP_VERSION` to the version shown beside the copy, or a newer one, never an older one.
2. Look at the copies, then restore one:

```bash
./deploy/restore.sh            # list
./deploy/restore.sh latest     # or the ID of an older copy
```

3. Move the static IP to the new server, or change the DNS records. Then do "Before you switch everything back on" below, and set up the timers (section 9, step 4).

In our test an almost empty shop took **36 seconds** from nothing. A real one takes longer, mostly to download the photos.

### Over a shop that still runs
Add `--replace`; without it the script refuses. The copy is prepared beside the running shop, so it is away only for the last half minute. If the restored shop does not start, the script puts the old one back.

```bash
./deploy/restore.sh d31b45e3 --replace
```

The old database is kept. Delete it when you are sure: `./deploy/restore.sh cleanup`. Uploaded files are added or repaired, never removed.

### Before you switch everything back on
The shop is open again, but **sends no email, makes no refund and does no background work** until you say so. What was waiting when the copy was made has probably been done since, and would happen twice.

1. See what is held: `./deploy/restore.sh held`
2. **Refunds.** Look each order up in Stripe.
   - Stripe already shows the refund: `./deploy/restore.sh done 12`
   - It does not: `./deploy/restore.sh release 12`

   Stripe recognises a repeated refund only for about a day, so do not guess.
3. **Unpaid orders in the copy.** If Stripe shows one as paid, open its `payment_intent.succeeded` event in Stripe and choose **Resend** (possible for 15 days). The order becomes paid. Do this *before* step 7, or the order expires.
4. **Payments since the copy whose order does not exist.** List Stripe's payments from the time of the copy until now, and look for each order number in the admin. Where there is none, the order is lost: contact the customer, then refund in Stripe or enter the order again. Do the same for refunds made since the copy: the shop does not know about them.
5. **Emails.** They were probably sent minutes after the copy: `./deploy/restore.sh done emails`. To send them after all: `release emails`.
6. **Campaigns and draws.** A campaign that was being sent is paused, and a scheduled one is a draft again: check before sending. If a **draw** closed after the copy, its winners were already told: do not go on until you have decided what to do, because the shop would draw again.
7. Switch everything on: `./deploy/restore.sh resume`

An update, or `docker compose … up -d`, also switches it back on.

> Tried on the practice shop on 2026-12-22 ([testing.md](testing.md), part 2): `release`, `done` and `resume`, a restored shop that does not start (the old one was back within a minute), a damaged copy, and a restore stopped halfway.

### Practice, every three months
A backup nobody has restored is only a hope. Practise on your own computer, never on the real server:

1. Set up "Rehearse production" in [setup.md](setup.md), steps 1 and 2, but do not start the shop. In `.env.rehearsal` use the real `BACKUP_REPOSITORY`, `BACKUP_PASSWORD`, both `BACKUP_AWS_…` keys and `MFA_ENCRYPTION_KEY`. **Leave the three Stripe keys and `BACKUP_PING_URL` empty.** Email goes to a local inbox, so no customer hears from it.
2. In Git Bash, in the same terminal as the `export` line of setup.md:

```bash
export MSYS_NO_PATHCONV=1 COMPOSE_ENV_FILES=.env.rehearsal
docker compose build
./deploy/restore.sh latest
```

3. Open https://shop.localhost:8443, sign in with your own two-step code, and look at the newest orders and a few photos. Write the date, the time it took and anything odd in the table below.
4. **Never run `backup.sh` or `update.sh` there**: they would store the practice shop among the real copies. Then delete it all, because it holds real customers' data, together with `.env.rehearsal`:

```bash
docker compose -p block-and-sole-rehearsal --profile backup down -v
```

| Date | Copy | Took | Result |
|---|---|---|---|
| 2026-12-22 | test data, stand-in for S3 | 36 s | From nothing: every table and file equal, except the held emails, refunds and campaigns. Two-step sign-in worked; the private photo stayed private. |
| 2026-12-22 | an older copy over a running shop | 28 s | Everything equal; a photo damaged on purpose was repaired. |

## 14. Logs and health

```bash
cd /opt/block-and-sole
docker compose -f compose.prod.yaml ps                          # everything should say "healthy" or "Up"
docker compose -f compose.prod.yaml logs --tail 100 backend     # the shop; add -f to follow
docker compose -f compose.prod.yaml logs --tail 100 caddy       # certificates
df -h && docker system df                                       # disk
```

Each part keeps at most 50 MB of logs. They hold no passwords, card data or full addresses. Metrics are closed: if you ever collect them, raise `management.metrics.web.server.max-uri-tags` (the shop has more than 100 addresses) and keep them off the internet.

## 15. When the shop is down

| You see | Look at | Usually |
|---|---|---|
| Nothing answers | Lightsail console: is the server running? | Start it. The shop follows by itself. |
| Certificate warning | `logs caddy` | DNS points elsewhere, or port 80 is closed. |
| "Being updated" for more than two minutes | `ps`, then `logs --tail 50 backend` | The backend refuses to start and says why, often a setting in `.env`. After an update: section 11. |
| The site opens but shows no products | `logs backend`, `ps` | PostgreSQL is not healthy, often a full disk. |
| "Payments are unavailable" | `.env`, Stripe's status page | Missing or mixed Stripe keys. |
| Paid orders stay unpaid | Stripe → Webhooks | Wrong signing secret. Correct it, then resend the failed events. |
| No emails arrive | `logs backend`, SES console | SES still in the sandbox, or paused for bounces. The shop retries for about 8 hours. |

If the server is lost, or you think someone else has been on it: make a new one (section 13) and **change every secret except `MFA_ENCRYPTION_KEY` and `BACKUP_PASSWORD`** first. Restore a copy from before the break-in. If customers' data may have been seen, get legal advice the same day: Canadian privacy law can require you to report it.
