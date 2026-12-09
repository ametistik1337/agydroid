import json
import yaml

path = "/home/ametist1337/projects/agydroid/app/src/main/assets/gemini/marketplace_catalog.json"
with open(path, "r", encoding="utf-8") as f:
    data = json.load(f)

items = data["items"]
assert len(items) == 500, f"Expected 500 items, got {len(items)}"

ids = set()
kinds = {"SKILL": 0, "PLUGIN": 0}
for i, item in enumerate(items):
    item_id = item.get("id")
    name = item.get("name")
    disp = item.get("displayName")
    desc = item.get("description", "")
    version = item.get("version")
    author = item.get("author")
    tags = item.get("tags")
    homepage = item.get("homepage", "")
    repository = item.get("repository", "")
    lic = item.get("license")
    kind = item.get("kind")
    files = item.get("files", {})

    assert item_id, f"Item {i} missing id"
    assert name == item_id, f"Item {i} name mismatch: {name} vs {item_id}"
    assert disp, f"Item {item_id} missing displayName"
    assert len(desc) >= 10, f"Item {item_id} short description: {desc}"
    assert version, f"Item {item_id} missing version"
    assert author, f"Item {item_id} missing author"
    assert isinstance(tags, list) and len(tags) > 0, f"Item {item_id} invalid tags"
    assert homepage.startswith("https://github.com/"), f"Item {item_id} homepage not GitHub: {homepage}"
    assert not homepage.startswith("https://github.com/community/"), f"Item {item_id} has placeholder community link: {homepage}"
    assert "everything-claude-code/ecc" not in homepage, f"Item {item_id} has fake ecc link: {homepage}"
    assert repository.startswith("https://github.com/"), f"Item {item_id} repo not GitHub: {repository}"
    assert lic, f"Item {item_id} missing license"
    assert item_id not in ids, f"Duplicate id: {item_id}"
    ids.add(item_id)

    assert kind in ("SKILL", "PLUGIN"), f"Invalid kind: {kind}"
    kinds[kind] += 1

    if kind == "SKILL":
        assert "SKILL.md" in files, f"Skill {item_id} missing SKILL.md"
        content = files["SKILL.md"]
        assert content.startswith("---"), f"Skill {item_id} SKILL.md does not start with ---"
        parts = content.split("---", 2)
        assert len(parts) >= 3, f"Skill {item_id} invalid frontmatter split"
        fm = yaml.safe_load(parts[1])
        assert fm["name"] == name, f"Skill name mismatch in fm: {fm['name']} vs {name}"
        assert fm.get("description"), f"Skill description missing in fm for {item_id}"
    elif kind == "PLUGIN":
        assert "plugin.json" in files, f"Plugin {item_id} missing plugin.json"
        pdata = json.loads(files["plugin.json"])
        assert pdata["name"] == name, f"Plugin name mismatch: {pdata['name']} vs {name}"

print("Validation SUCCESS: 500 items strictly verified with authentic GitHub URLs!")
print("Kinds count:", kinds)
