Change: {{baseSha}}..{{headSha}}

Changed symbols:
{{#changed}}
- {{changeType}} {{symbol}}
{{/changed}}
{{#moreChanged}}
{{moreChanged}}
{{/moreChanged}}

Verified findings (already reported; do not repeat them):
{{#verified}}
- {{category}}: {{title}}
{{/verified}}
{{#moreVerified}}
{{moreVerified}}
{{/moreVerified}}
{{#noVerified}}
- none
{{/noVerified}}

{{#evidence}}
<evidence id="{{id}}" path="{{path}}" side="{{side}}" lines="{{startLine}}-{{endLine}}"{{#symbol}} symbol="{{symbol}}"{{/symbol}}{{#via}} via="{{via}}"{{/via}}>
{{content}}
</evidence>
{{/evidence}}
