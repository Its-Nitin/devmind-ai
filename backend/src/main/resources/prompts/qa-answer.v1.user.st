Repository revision: {{shortSha}}
Question: {{question}}

{{#evidence}}
<evidence id="{{id}}" path="{{path}}" lines="{{startLine}}-{{endLine}}"{{#symbol}} symbol="{{symbol}}"{{/symbol}}>
{{content}}
</evidence>
{{/evidence}}
